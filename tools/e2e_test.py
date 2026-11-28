#!/usr/bin/env python3
"""WeChatAI App 真机端到端测试

验证链路：
  PC 测试脚本 --HTTP(adb forward)--> 手机上的 WeChatAI App（真实 SQLite/引擎）
  App --HTTP(adb reverse)--> PC 上的 mock LLM 服务

覆盖：桥接鉴权、消息回复、工具调用、记忆巩固、人格反思、暂停、去重、心跳。
"""
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
from html import unescape

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ADB = os.environ.get("ADB", "adb")
PKG = "com.wechatai.app"
APK = os.path.join(ROOT, "app", "build", "outputs", "apk", "debug", "app-debug.apk")
BRIDGE = "http://127.0.0.1:18765"
LLM_PORT = 19090
BRIDGE_PORT = 18765
# 与 plugin/WeChatAI/info.prop 的 version 保持一致（审查文档不一致 #9：e2e 曾上报失真的 1.0.0）。
# 协议向后兼容、字段可选，此值仅用于心跳/事件上报展示。
PLUGIN_VERSION = "1.3.4"
TOKEN = ""
passed = 0
failed = []


def run(cmd, check=False, timeout=120):
    # 显式指定 UTF-8：中文 Windows 下 text=True 会用 GBK 解码 adb 输出的中文/UTF-8 字节，
    # 解码失败会让捕获线程崩溃、stdout 变成 None（历史 bug：e2e 在国区 Windows 直接抛 TypeError）。
    r = subprocess.run(
        cmd, shell=True, capture_output=True, timeout=timeout,
        text=True, encoding="utf-8", errors="replace",
    )
    if check and r.returncode != 0:
        raise RuntimeError(f"command failed: {cmd}\n{r.stdout}\n{r.stderr}")
    return r


def adb(*args, timeout=120):
    return run(" ".join([ADB] + list(args)), timeout=timeout)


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
        with urllib.request.urlopen(req, timeout=timeout) as resp:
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
    end = time.time() + timeout
    while time.time() < end:
        code, body = http("GET", "/v1/ping", token=TOKEN, timeout=5)
        if code == 200 and body.get("ok"):
            return body
        time.sleep(1)
    return None


def read_token():
    last = ""
    for _ in range(15):
        r = adb("shell", "run-as", PKG, "cat", "shared_prefs/wechatai_settings.xml")
        text = r.stdout or ""
        m = re.search(r"<string name=\"settings_json\">(.*?)</string>", text, re.S)
        if m:
            raw = unescape(m.group(1))
            settings = json.loads(raw)
            token = settings.get("bridge", {}).get("token", "")
            if token:
                return token, settings
        last = text
        time.sleep(1)
    raise RuntimeError("无法读取 settings_json，请确认已启动过 App\n" + last[:500])


def base_settings(token, old):
    """构造完整设置 JSON（保留旧设置中的未知字段结构，覆盖测试所需字段）"""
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


def main():
    global TOKEN
    print("==== WeChatAI 真机 E2E 测试 ====")
    if not os.path.exists(APK):
        print(f"APK 不存在: {APK}，请先构建")
        return 2

    # 1. 安装并启动
    r = adb("install", "-r", "-t", f'"{APK}"')
    check("安装 APK", "Success" in r.stdout, r.stdout.strip().splitlines()[-1] if r.stdout.strip() else "")
    adb("shell", "am", "force-stop", PKG)
    start = adb("shell", "am", "start", "-W", "-n", f"{PKG}/.ui.MainActivity")
    print("launch:", (start.stdout + start.stderr).strip()[-160:])
    time.sleep(3)

    # 2. 端口转发与令牌
    adb("forward", "--remove", f"tcp:{BRIDGE_PORT}")
    r = adb("forward", f"tcp:{BRIDGE_PORT}", f"tcp:{BRIDGE_PORT}")
    check("adb forward 桥接端口", "error" not in (r.stdout + r.stderr).lower(), (r.stdout + r.stderr).strip())
    TOKEN, old_settings = read_token()
    check("读取桥接令牌", len(TOKEN) > 8)
    ping = wait_ping()
    check("App 桥接服务可用", ping is not None, str(ping)[:120])

    # 3. 启动 mock LLM 并反向映射
    adb("reverse", "--remove", f"tcp:{LLM_PORT}")
    r = adb("reverse", f"tcp:{LLM_PORT}", f"tcp:{LLM_PORT}")
    check("adb reverse LLM 端口", "error" not in (r.stdout + r.stderr).lower(), (r.stdout + r.stderr).strip())
    mock = subprocess.Popen([sys.executable, os.path.join(ROOT, "tools", "mock_llm.py"), str(LLM_PORT)],
                            stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    time.sleep(1.5)
    try:
        # 4. 鉴权
        code, body = http("GET", "/v1/ping")
        check("无令牌被拒绝", code == 401, f"code={code}")
        code, _ = http("GET", "/v1/ping", token="wrong-token")
        check("错误令牌被拒绝", code == 401, f"code={code}")

        # 5. 下发测试配置并重启桥接
        settings = base_settings(TOKEN, old_settings)
        code, body = http("POST", "/v1/debug/settings", settings, token=TOKEN)
        check("下发模型/行为配置", code == 200 and body.get("ok"), f"code={code}")
        ping = wait_ping()
        check("重启后桥接可用", ping is not None)
        code, body = http("POST", "/v1/debug/reset", token=TOKEN)
        check("清空历史数据", code == 200 and body.get("ok"))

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
        check("自我叙事已生成", "倾听" in narrative, narrative[:100])
        empathy = persona.get("traits", {}).get("empathy", 0)
        check("性格变化有界(<=0.05/次)", 0 < empathy <= 0.7, f"empathy={empathy}")
        check("演化历史已记录", len(state.get("evolutions", [])) >= 1, str(state.get("evolutions"))[:120])

        # 12. 暂停
        paused_settings = json.loads(json.dumps(settings))
        paused_settings["paused"] = True
        http("POST", "/v1/debug/settings", paused_settings, token=TOKEN)
        time.sleep(0.8)
        code, body = http("POST", "/v1/event", event_payload("e2e-paused", "暂停时不要回复"), token=TOKEN)
        check("暂停后跳过回复", body.get("action") == "skip" and body.get("reason") == "paused", json.dumps(body, ensure_ascii=False))
        paused_settings["paused"] = False
        http("POST", "/v1/debug/settings", paused_settings, token=TOKEN)
        time.sleep(0.8)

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
            harness = subprocess.run(["bash", run_sh, "real", str(BRIDGE_PORT), TOKEN],
                                     capture_output=True, text=True, encoding="utf-8", errors="replace",
                                     timeout=240, cwd=ROOT)
            out = (harness.stdout or "") + (harness.stderr or "")
            check("插件↔App 联调全部通过", "全部通过" in out, out.strip().splitlines()[-1] if out.strip() else "no output")
            if "全部通过" not in out:
                print(out[-1500:])
        except Exception as exc:
            check("插件↔App 联调全部通过", False, str(exc))
    finally:
        mock.terminate()
        try:
            mock.wait(timeout=5)
        except Exception:
            mock.kill()
        adb("forward", "--remove", f"tcp:{BRIDGE_PORT}")
        adb("reverse", "--remove", f"tcp:{LLM_PORT}")

    print("\n===== App E2E 结果 =====")
    print(f"通过: {passed}，失败: {len(failed)}")
    for f in failed:
        print("  ✗ " + f)
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())