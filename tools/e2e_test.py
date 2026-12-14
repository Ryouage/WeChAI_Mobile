#!/usr/bin/env python3
"""WeChatAI App 真机端到端测试

验证链路：
  PC 测试脚本 --HTTP(adb forward)--> 手机上的 WeChatAI App（真实 SQLite/引擎）
  App --HTTP(adb reverse)--> PC 上的 mock LLM 服务

覆盖：桥接鉴权、消息回复、工具调用、记忆巩固、人格反思、暂停、去重、心跳。
"""
import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from contextlib import ExitStack
from pathlib import Path

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ADB = os.environ.get("ADB", "adb")
PKG = "com.wechatai.app"
WECHAT_PKG = "com.tencent.mm"
SERIAL = ""
USER_ID = 0
BRIDGE = ""
LLM_PORT = 0
BRIDGE_PORT = 0
FORWARD_PORT = 0
PLUGIN_VERSION = ""
TOKEN = ""
passed = 0
failed = []


def adb(*args, timeout=120):
    return subprocess.run(
        [ADB, "-s", SERIAL, *args], capture_output=True, timeout=timeout,
        text=True, encoding="utf-8", errors="replace",
    )


def check(name, ok, detail=""):
    global passed
    if ok:
        passed += 1
        print(f"PASS {name}" + (f"  [{detail}]" if detail else ""))
    else:
        failed.append(name)
        print(f"FAIL {name}" + (f"  [{detail}]" if detail else ""))


def http(method, path, body=None, token=None, timeout=150):
    url = BRIDGE + path
    data = None
    headers = {"Content-Type": "application/json; charset=utf-8"}
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
    if token is not None:
        headers["X-WCAI-Token"] = token
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with HTTP_OPENER.open(req, timeout=timeout) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "ignore")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw}
    except Exception as e:
        return 0, {"error": str(e)}


def wait_ping(timeout=40):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        code, body = http("GET", "/v1/ping", token=TOKEN, timeout=5)
        if code == 200 and body.get("ok"):
            return body
        time.sleep(1)
    return None


def read_persisted_settings():
    for _ in range(15):
        result = adb("shell", "run-as", PKG, "--user", str(USER_ID),
                     "cat", "shared_prefs/wechatai_settings.xml")
        if result.returncode == 0:
            try:
                node = ET.fromstring(result.stdout).find("./string[@name='settings_json']")
                settings = json.loads(node.text) if node is not None else {}
                bridge = settings.get("bridge") if isinstance(settings, dict) else None
                token = bridge.get("token") if isinstance(bridge, dict) else None
                if isinstance(token, str) and token.strip():
                    return token, settings
            except (ET.ParseError, ValueError, TypeError):
                pass
        time.sleep(1)
    raise RuntimeError("无法读取隔离用户的桥接设置，请确认使用 debug App")


def read_token():
    # Take the revision before reading the settings so a concurrent save invalidates the CAS.
    revision = require_empty_bridge()
    token, settings = read_persisted_settings()
    return token, settings, revision


def base_settings(token):
    """创建隔离测试配置。"""
    return {
        "provider": {
            "type": "openai",
            "name": "MockLLM",
            "baseUrl": f"http://127.0.0.1:{LLM_PORT}/v1",
            "apiKey": "test-key",
            "model": "mock-model",
            "temperature": 0.8,
            "maxTokens": 500,
            "timeoutMs": 30000,
        },
        "agent": {
            "agentName": "小满",
            "basePersona": "",
            "autoReplyEnabled": True,
            "evolutionEnabled": True,
            "maxHistoryMessages": 12,
            "maxPromptChars": 8000,
            "maxReplyChars": 300,
            "maxReplyParts": 2,
            "quietHours": "",
            "consolidationEveryMessages": 99,
            "reflectionEveryTurns": 2,
            "maxToolRounds": 2,
            "memoryTopK": 8,
            "evolutionRate": 1.0,
            "groupReplyEnabled": True,
            "proactiveEnabled": False,
        },
        # P2-4（2026-11-28）：memory_save 默认改为 off（防记忆投毒）。本脚本要验证「巩固产生摘要/记忆」，
        # 因此显式打开 memory_save（否则 debug 巩固接口会返回 memory_disabled）。
        "tools": {"memory_save": "auto", "memory_search": "auto", "time_now": "auto"},
        "search": {"provider": "none", "endpoint": "", "apiKey": "", "maxResults": 5},
        "bridge": {"port": BRIDGE_PORT, "token": token, "authEnabled": True, "allowRemote": False},
        "triggers": {
            "enabled": True,
            "trigger_mode": "all",
            "keyword": "",
            "prefix": "",
            "group_enabled": True,
            "group_trigger_mode": "at_me",
            "whitelist_users": [],
            "blacklist_users": [],
            "whitelist_groups": [],
            "blacklist_groups": [],
            "rate_limit_per_min": 60,
            "quiet_hours": "",
            "reply_prefix": "",
            "max_reply_parts": 2,
            "typing_hint": False,
            "owner_wxid": "wxid_e2e_self",
        },
        "paused": False,
        "setupCompleted": True,
        "autoStart": True,
    }


def event_payload(event_id, text, talker="wxid_e2e_friend", name="测试好友", is_group=False, at_me=False):
    now = int(time.time() * 1000)
    return {
        "protocol": 1,
        "event_id": event_id,
        "plugin_version": PLUGIN_VERSION,
        "host": {"ver_name": "8.0.71", "ver_code": "3080", "login_wxid": "wxid_e2e_self", "device": "e2e"},
        "message": {
            "msg_id": now,
            "talker": talker,
            "sender": talker,
            "sender_name": name,
            "is_group": is_group,
            "is_at_me": at_me,
            "text": text,
            "create_time": now,
        },
        "history": [],
        "extra": {},
    }


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


HTTP_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())


def port(value):
    number = int(value)
    if not 1024 <= number <= 65535:
        raise argparse.ArgumentTypeError("端口应在 1024–65535")
    return number


def plugin_version():
    props = Path(ROOT, "plugin", "WeChatAI", "info.prop").read_text(encoding="utf-8-sig")
    match = re.search(r"^version\s*=\s*(\S+)", props, re.MULTILINE)
    if not match:
        raise RuntimeError("插件源码缺少版本号")
    return match.group(1)


def stop_mock(mock):
    mock.terminate()
    try:
        mock.wait(timeout=5)
    except subprocess.TimeoutExpired:
        mock.kill()
        mock.wait(timeout=5)


def require_isolated_user():
    result = adb("shell", "pm", "list", "packages", "--user", str(USER_ID))
    packages = set(result.stdout.splitlines())
    if result.returncode or f"package:{PKG}" not in packages:
        raise RuntimeError("无法确认目标用户已安装测试 App")
    if f"package:{WECHAT_PKG}" in packages:
        raise RuntimeError("目标用户已安装微信，请使用空白的独立测试用户")


def require_blank_settings(settings):
    bridge = settings["bridge"]
    if bridge.get("port") != BRIDGE_PORT or bridge.get("authEnabled") is not True:
        raise RuntimeError("测试用户的桥接端口或鉴权设置与测试参数不符")
    providers = (
        settings["provider"], settings["vision"]["provider"], settings["asr"]["provider"],
        settings["search"],
    )
    if (settings.get("setupCompleted") or settings.get("paused") or settings.get("modelProfiles")
            or settings["agent"].get("basePersona") or settings["triggers"].get("owner_wxid")
            or any(provider.get("apiKey") for provider in providers)):
        raise RuntimeError("检测到已有设置，请使用尚未初始化的独立测试用户")


def read_debug_state():
    code, state = http("GET", "/v1/debug/state", token=TOKEN)
    if code != 200 or state.get("ok") is not True:
        raise RuntimeError("调试桥不可用")
    return state


def settings_revision(state):
    if "settings_revision" not in state:
        return None
    revision = state["settings_revision"]
    if type(revision) is not int or revision < 1:
        raise RuntimeError("调试桥返回无效的设置修订号")
    return revision


def require_empty_bridge():
    state = read_debug_state()
    stats = state.get("stats")
    if (not isinstance(stats, dict)
            or any(type(stats.get(key)) is not int or stats[key] != 0
                   for key in ("messages", "memories", "contacts", "replies_today"))
            or type(stats.get("persona_version")) is not int or stats["persona_version"] not in (0, 1)
            or any(state.get(key) != [] for key in ("attitudes", "summaries", "memories", "tool_audit", "evolutions"))):
        raise RuntimeError("无法确认 App 资料为空，请使用空白的独立测试用户")
    return settings_revision(state)


def remove_mapping(direction, endpoint):
    result = adb(direction, "--remove", endpoint)
    if result.returncode:
        raise RuntimeError(f"无法撤销本次申请的 adb {direction} {endpoint}")


def wait_mock(mock, ready_file):
    deadline = time.monotonic() + 5
    while time.monotonic() < deadline:
        if mock.poll() is not None:
            break
        if ready_file.is_file():
            return
        time.sleep(0.05)
    raise RuntimeError("本地 mock 模型未就绪，请核对宿主端口")


def save_settings(settings, expected, *, require_empty=False):
    body = dict(settings)
    if expected is not None:
        body["expect_revision"] = expected
    if require_empty:
        body["require_empty_data"] = True
    code, response = http("POST", "/v1/debug/settings", body, token=TOKEN)
    if code == 409:
        conflict = response.get("code")
        if conflict == "settings_conflict":
            raise RuntimeError("settings_conflict: App 设置修订号已变化，停止写入")
        if conflict == "data_not_empty":
            raise RuntimeError("data_not_empty: App 已有资料，停止写入")
    if code != 200 or response.get("ok") is not True:
        raise RuntimeError("写入隔离测试设置失败")


def restore_settings(settings):
    code, response = http("POST", "/v1/debug/reset", {"settings": settings}, token=TOKEN)
    return code == 200 and response.get("ok") is True and response.get("settings_restored") is True


def main():
    global SERIAL, USER_ID, TOKEN, BRIDGE, BRIDGE_PORT, FORWARD_PORT, LLM_PORT, PLUGIN_VERSION
    parser = argparse.ArgumentParser(description="对已安装的隔离 Android 用户运行 WeChatAI E2E")
    parser.add_argument("--serial", required=True, help="指定 adb 设备序列号")
    parser.add_argument("--user", type=int, required=True, help="仅限独立 Android 测试用户")
    parser.add_argument("--device-bridge-port", type=port, required=True)
    parser.add_argument("--host-bridge-port", type=port, required=True)
    parser.add_argument("--device-llm-port", type=port, required=True)
    parser.add_argument("--host-llm-port", type=port, required=True)
    parser.add_argument("--plugin-version", default=None, help="默认为插件源码版本")
    parser.add_argument("--keep-data", action="store_true", help="保留测试资料及设置，供人工检查现场")
    args = parser.parse_args()
    if args.user <= 0 or args.user == 999:
        parser.error("请使用独立测试用户")
    if args.host_bridge_port == args.host_llm_port or args.device_bridge_port == args.device_llm_port:
        parser.error("同一侧的桥接端口和 mock 模型端口须分开")

    SERIAL, USER_ID = args.serial, args.user
    BRIDGE_PORT, FORWARD_PORT = args.device_bridge_port, args.host_bridge_port
    LLM_PORT, PLUGIN_VERSION = args.device_llm_port, args.plugin_version or plugin_version()
    BRIDGE = f"http://127.0.0.1:{FORWARD_PORT}"
    recovery = "未写入"

    def report_instance():
        print(f"测试实例: user={USER_ID} serial={SERIAL} 恢复={recovery}")

    def recover():
        nonlocal recovery
        try:
            restored = restore_settings(old)
        except Exception:
            restored = False
        recovery = "成功" if restored else "失败"
        if not restored:
            print("警告：测试用户残留本次资料，复跑前须手工清理或新建用户", file=sys.stderr)

    with ExitStack() as cleanup:
        cleanup.callback(report_instance)
        require_isolated_user()
        print(f"==== WeChatAI Android E2E · user {USER_ID} ====")
        start = adb("shell", "am", "start", "--user", str(USER_ID), "-W", "-n", f"{PKG}/.ui.MainActivity")
        if start.returncode or "Error" in start.stdout or "Error" in start.stderr:
            raise RuntimeError("无法启动隔离用户中已安装的 App")
        TOKEN, old = read_persisted_settings()
        require_blank_settings(old)

        forwarded = adb("forward", "--no-rebind", f"tcp:{FORWARD_PORT}", f"tcp:{BRIDGE_PORT}")
        if forwarded.returncode:
            raise RuntimeError("无法申请专用 adb forward")
        cleanup.callback(remove_mapping, "forward", f"tcp:{FORWARD_PORT}")
        if wait_ping() is None:
            raise RuntimeError("隔离用户的桥接服务未就绪")
        check("App 桥接服务可用", True)
        initial_revision = require_empty_bridge()

        code, _ = http("GET", "/v1/ping")
        if code != 401:
            raise RuntimeError("桥接未拒绝无令牌请求，停止写入测试设置")
        check("无令牌被拒绝", True)
        code, _ = http("GET", "/v1/ping", token="wrong-token")
        if code != 401:
            raise RuntimeError("桥接未拒绝错误令牌，停止写入测试设置")
        check("错误令牌被拒绝", True)

        log_dir = Path(cleanup.enter_context(tempfile.TemporaryDirectory(prefix="wcai-e2e-")))
        ready_file = log_dir / "ready"
        env = {**os.environ, "WCAI_MOCK_BIND": "127.0.0.1",
               "WCAI_MOCK_LOG": str(log_dir / "requests.log"), "WCAI_MOCK_READY": str(ready_file)}
        mock = subprocess.Popen(
            [sys.executable, os.path.join(ROOT, "tools", "mock_llm.py"), str(args.host_llm_port)],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, env=env,
        )
        cleanup.callback(stop_mock, mock)
        wait_mock(mock, ready_file)
        reversed_port = adb("reverse", "--no-rebind", f"tcp:{LLM_PORT}", f"tcp:{args.host_llm_port}")
        if reversed_port.returncode:
            raise RuntimeError("无法申请专用 adb reverse")
        cleanup.callback(remove_mapping, "reverse", f"tcp:{LLM_PORT}")

        # 首次写入前复核，避免覆盖准备期间出现的配置或资料。
        token, latest, revision = read_token()
        if token != TOKEN or latest != old or initial_revision != revision:
            raise RuntimeError("测试准备期间桥接配置已变化")
        settings = base_settings(TOKEN)
        settings["agent"]["basePersona"] = "隔离测试人格"  # 模拟已有初始人设，允许反思
        save_settings(settings, revision, require_empty=True)
        if args.keep_data:
            recovery = "保留(--keep-data)"
        else:
            cleanup.callback(recover)
        if wait_ping() is None:
            raise RuntimeError("写入隔离测试设置后桥接未就绪")
        check("下发模型/行为配置且桥接可用", True)

        # 6. 插件配置接口
        code, body = http("GET", "/v1/plugin/config", token=TOKEN)
        cfg = body.get("config", {})
        check("插件配置接口", code == 200 and cfg.get("trigger_mode") == "all", json.dumps(cfg, ensure_ascii=False)[:120])

        # 7. 普通消息 → 回复
        code, body = http("POST", "/v1/event", event_payload("e2e-1", "在吗？我最近考试压力好大"), token=TOKEN)
        check("消息得到回复", code == 200 and body.get("action") == "reply", json.dumps(body, ensure_ascii=False)[:200])
        reply_text = body.get("reply", {}).get("text", "")
        check("回复内容正确", "小满" in reply_text, reply_text[:80])
        check("回复包含延迟/分段", isinstance(body.get("reply", {}).get("parts"), list))

        # 8. 工具调用（time_now）
        rid = "e2e-2"
        code, body = http("POST", "/v1/event", event_payload(rid, "现在几点了？"), token=TOKEN)
        check("工具调用消息得到回复", code == 200 and body.get("action") == "reply", json.dumps(body, ensure_ascii=False)[:200])
        code, state = http("GET", "/v1/debug/state", token=TOKEN)
        tools = [a.get("tool") for a in state.get("tool_audit", [])]
        check("工具调用被审计", "time_now" in tools, str(tools))

        # 9. 重复事件去重
        payload = event_payload("e2e-dup", "重复消息")
        http("POST", "/v1/event", payload, token=TOKEN)
        code, body = http("POST", "/v1/event", payload, token=TOKEN)
        check("重复事件被去重", body.get("action") == "skip" and body.get("reason") == "duplicate", json.dumps(body, ensure_ascii=False))

        # 10. 记忆巩固
        code, body = http("POST", "/v1/debug/consolidate", {"talker": "wxid_e2e_friend", "display_name": "测试好友"}, token=TOKEN)
        check("记忆巩固执行", code == 200 and body.get("ok"), json.dumps(body, ensure_ascii=False))
        check("生成关系摘要", body.get("summarized") is True)
        check("提取长期记忆", (body.get("memories_added") or 0) >= 1, str(body.get("memories_added")))
        check("更新关系态度", body.get("attitude_updated") is True)
        code, state = http("GET", "/v1/debug/state", token=TOKEN)
        # 断言「本会话对话内容被巩固落库」：mock 从提示词里抽取事实（第 7 步发过「我最近考试压力好大」），
        # 因此摘要/记忆里应出现「考试」。历史版本这里断言「火锅」（mock 早期默认分支文案），
        # 与「内容随对话入库」的验证意图不符，且 mock 修复遮蔽 bug 后该分支不可达（见 docs/06 §17.5）。
        summaries = state.get("summaries", [])
        mems = state.get("memories", [])
        check("摘要内容落库", any("考试" in (s.get("summary") or "") for s in summaries), json.dumps(summaries, ensure_ascii=False)[:200])
        check("记忆内容落库", any("考试" in (m.get("text") or "") for m in mems), json.dumps(mems, ensure_ascii=False)[:200])
        attitudes = state.get("attitudes", [])
        check("态度数值提升", any(a.get("affinity", 0) > 0.5 for a in attitudes), json.dumps(attitudes, ensure_ascii=False)[:200])

        # 11. 人格反思：多轮互动 + 巩固，累计到反思阈值后自动反思
        for i in range(2):
            http("POST", "/v1/event", event_payload(f"e2e-more-{i}", f"今天也在准备考试，压力有点大（{i}）"), token=TOKEN)
            code, cbody = http("POST", "/v1/debug/consolidate", {"talker": "wxid_e2e_friend", "display_name": "测试好友"}, token=TOKEN)
        code, body = http("POST", "/v1/debug/reflect", token=TOKEN)
        check("人格反思接口", code == 200 and body.get("ok"), json.dumps(body, ensure_ascii=False))
        code, state = http("GET", "/v1/debug/state", token=TOKEN)
        persona = state.get("persona", {})
        check("人格版本递增", persona.get("version", 0) >= 2, f"version={persona.get('version')}")
        narrative = persona.get("self_narrative", "")
        check("反思仅更新结构化性格", not narrative and not persona.get("style"))
        empathy = persona.get("traits", {}).get("empathy", 0)
        check("性格变化有界(<=0.05/次)", 0.6 < empathy <= 0.65 + 1e-9, f"empathy={empathy}")
        check("演化历史已记录", len(state.get("evolutions", [])) >= 1, str(state.get("evolutions"))[:120])

        # 12. 暂停
        paused_settings = json.loads(json.dumps(settings))
        paused_settings["paused"] = True
        save_settings(paused_settings, settings_revision(read_debug_state()))
        code, body = http("POST", "/v1/event", event_payload("e2e-paused", "暂停时不要回复"), token=TOKEN)
        check("暂停后跳过回复", body.get("action") == "skip" and body.get("reason") == "paused", json.dumps(body, ensure_ascii=False))
        save_settings(settings, settings_revision(read_debug_state()))

        # 13. 心跳
        code, body = http("POST", "/v1/heartbeat", {"login_wxid": "wxid_e2e_self", "plugin_version": PLUGIN_VERSION, "host_ver": "8.0.71"}, token=TOKEN)
        check("插件心跳上报", code == 200 and body.get("ok"), "")
        code, state = http("GET", "/v1/debug/state", token=TOKEN)
        check("状态显示插件在线", state.get("state", {}).get("plugin_last_seen", 0) > 0)

        # 13b. C3/C4 debug 路由（审查「测试缺口 7」）：history/reanalyze 的可达性与参数容错。
        # 口径：本脚本下发的 settings（base_settings）不含 vision 配置 → 视觉未配置，
        # 因此 reanalyze 断言 400 + code=vision_not_configured（C4.4 边界：不触发回复、不写 L1/L2）。
        # 「视觉已配置 → 200 + scanned/processed/cache_hits/api_calls/failures/missing 六字段」
        # 分支由 AgentEngineTest 的 C4.4 单测覆盖（docs/06 §2），e2e 不重复下发视觉配置。
        code, body = http("GET", "/v1/debug/media/history?limit=5", token=TOKEN)
        check("媒体历史接口(limit=5)", code == 200 and body.get("ok") and isinstance(body.get("media"), list),
              f"code={code} total={body.get('total')}")
        code, body = http("POST", "/v1/debug/media/reanalyze", {"limit": 5, "force": False}, token=TOKEN)
        check("媒体重识别接口(视觉未配置 400)", code == 400 and body.get("code") == "vision_not_configured",
              f"code={code} {json.dumps(body, ensure_ascii=False)[:120]}")
        code, body = http("GET", "/v1/debug/media/history?talker=wxid_e2e_friend&limit=1", token=TOKEN)
        check("媒体历史接口(talker/limit 参数不崩)", code == 200 and body.get("ok"),
              f"code={code} total={body.get('total')}")

        # 14. 插件 ↔ App 联调：JVM 仿真插件 + 真实 App + Mock LLM
        run_sh = os.path.join(ROOT, "test", "plugin-harness", "run.sh")
        try:
            harness = subprocess.run(["bash", run_sh, "real", str(FORWARD_PORT)],
                                     env={**os.environ, "WCAI_HARNESS_TOKEN": TOKEN},
                                     capture_output=True, text=True, encoding="utf-8", errors="replace",
                                     timeout=240, cwd=ROOT)
            out = (harness.stdout or "") + (harness.stderr or "")
            harness_ok = harness.returncode == 0 and "全部通过" in out
            check("插件↔App 联调全部通过", harness_ok, out.strip().splitlines()[-1] if out.strip() else "no output")
            if not harness_ok:
                print(out[-1500:])
        except Exception as exc:
            check("插件↔App 联调全部通过", False, str(exc))

    print("\n===== App E2E 结果 =====")
    print(f"通过: {passed}，失败: {len(failed)}")
    for f in failed:
        print("  ✗ " + f)
    return 0 if not failed and recovery != "失败" else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (RuntimeError, subprocess.SubprocessError, OSError, KeyError, TypeError) as exc:
        print("E2E 中止:", exc, file=sys.stderr)
        sys.exit(2)
