#!/usr/bin/env python3
"""WeChatAI mock LLM 服务：模拟 OpenAI 兼容接口，返回工具协议/记忆 JSON。

用法: python tools/mock_llm.py [port]
"""
import json
import os
import socket
import sys
import time
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 19090
LOG_FILE = os.environ.get("WCAI_MOCK_LOG", "tools/mock_llm_requests.log")
lock = threading.Lock()
ASR_MOCK_TEXT = "明天下午三点记得开会，把材料也带上"
stats = {"requests": 0, "tool_calls": 0, "consolidations": 0, "reflections": 0, "vision": 0, "asr": 0}
req_log = []


def system_text(req_body: dict) -> str:
    for m in req_body.get("messages", []):
        if m.get("role") == "system":
            return m.get("content", "")
    return ""


def last_user_text(req_body: dict) -> str:
    for m in reversed(req_body.get("messages", [])):
        c = m.get("content", "")
        if isinstance(c, list):
            texts = [p.get("text", "") for p in c if isinstance(p, dict) and p.get("type") == "text"]
            if texts:
                return " ".join(texts)
        elif isinstance(c, str):
            return c
    return ""


def has_image_request(req_body: dict) -> bool:
    """检测请求里是否带图片（OpenAI image_url / Anthropic image / Gemini inline_data）。"""
    for m in req_body.get("messages", []):
        c = m.get("content")
        if isinstance(c, list):
            for p in c:
                if isinstance(p, dict) and p.get("type") in ("image_url", "image", "input_image"):
                    return True
    for c in req_body.get("contents", []) or []:
        if isinstance(c, dict):
            for p in c.get("parts", []) or []:
                if isinstance(p, dict) and "inline_data" in p:
                    return True
    return False


MOCK_VISION_TEXT = (
    "画面主体是一位蓝色长发、带猫耳的动漫少女角色，穿着黑白女仆装、白色围裙，正抬手做敬礼姿势；"
    "整体为 Q 版二次元插画风格，背景为纯白色。"
)


def shrink(obj, max_len=2000):
    """日志里截断超长字符串（base64），避免请求日志过大。"""
    if isinstance(obj, str):
        return obj if len(obj) <= max_len else (obj[:80] + "...(%d chars)" % len(obj))
    if isinstance(obj, list):
        return [shrink(x, max_len) for x in obj]
    if isinstance(obj, dict):
        return {k: shrink(v, max_len) for k, v in obj.items()}
    return obj


def detect_facts(text: str):
    """从对话提示词中识别可记忆事实（mock 专用，让记忆随对话内容变化）。"""
    rules = [
        ("美式咖啡", "preference", "阿渚喜欢喝美式咖啡", ["饮食", "咖啡"]),
        ("不太喜欢甜食", "preference", "阿渚不太喜欢甜食", ["饮食"]),
        ("甜食", "preference", "阿渚不太喜欢甜食", ["饮食"]),
        ("猫叫团团", "fact", "阿渚养了一只猫，叫团团", ["宠物", "猫"]),
        ("团团", "fact", "阿渚养了一只猫，叫团团", ["宠物", "猫"]),
        ("爬山", "event", "阿渚下周末打算去爬山", ["出行", "爬山"]),
        ("期末考试", "event", "阿渚最近在准备期末考试，压力较大", ["考试", "压力"]),
        ("考试", "event", "阿渚最近在准备考试", ["考试"]),
        ("项目上线", "event", "阿渚所在项目最近上线，心情不错", ["工作"]),
        ("名字", "fact", "对方的名字是阿渚", ["称呼"]),
        ("项目", "event", "阿渚最近在做项目", ["工作"]),
        ("吉他", "preference", "阿渚最近在学吉他", ["兴趣", "音乐"]),
        ("电影", "preference", "阿渚周末打算去看电影", ["娱乐", "电影"]),
        ("下雨", "preference", "阿渚喜欢下雨天", ["天气", "喜好"]),
        ("大理", "event", "阿渚下个月打算去大理旅行", ["旅行", "大理"]),
        ("旅行", "event", "阿渚计划去旅行", ["旅行"]),
        ("安静", "preference", "阿渚更喜欢安静的环境", ["性格", "环境"]),
        ("疲惫", "event", "阿渚最近工作有些疲惫", ["工作", "压力"]),
    ]
    found = []
    # 注意：循环变量不能叫 text —— 会遮蔽函数参数 text（历史 bug：每条规则永远命中，
    # 使「火锅」默认分支不可达，e2e「摘要内容落库 / 记忆内容落库」必然失败）。
    prompt = text
    for kw, kind, fact, tags in rules:
        if kw in prompt:
            found.append((kw, (kind, fact, tags)))
    # 去重（同一条记忆只保留一次）
    uniq = []
    seen = set()
    for kw, item in found:
        if item[1] in seen:
            continue
        seen.add(item[1])
        uniq.append((kw, item))
    return uniq


def make_content(req_body: dict) -> str:
    if has_image_request(req_body):
        stats["vision"] += 1
        return MOCK_VISION_TEXT
    sys_text = system_text(req_body)
    user_text = last_user_text(req_body)
    if "聊天记忆管理器" in sys_text:
        stats["consolidations"] += 1
        found = detect_facts(user_text)
        if found:
            summary = "；".join(t for _, (kind, t, tags) in found) + "。"
            topics = []
            for _, (kind, t, tags) in found:
                for tag in tags:
                    if tag not in topics:
                        topics.append(tag)
            return json.dumps({"summary": summary, "topics": topics[:8]}, ensure_ascii=False)
        return json.dumps({
            "summary": "两人是朋友关系；对方最近在准备考试，压力较大；约定周末一起吃火锅。",
            "topics": ["考试", "火锅"],
        }, ensure_ascii=False)
    if "长期记忆提取器" in sys_text:
        found = detect_facts(user_text)
        memories = []
        for _, (kind, t, tags) in found[:6]:
            memories.append({"kind": kind, "text": t, "importance": 8, "tags": tags})
        if not memories:
            memories = [
                {"kind": "preference", "text": "对方喜欢吃火锅，尤其是牛油锅底", "importance": 8, "tags": ["饮食"]},
                {"kind": "event", "text": "对方下周六要参加考试", "importance": 9, "tags": ["考试"]},
            ]
        return json.dumps({"memories": memories}, ensure_ascii=False)
    if "关系状态分析器" in sys_text:
        return json.dumps({
            "affinity_delta": 0.05, "trust_delta": 0.03, "patience_delta": 0.0,
            "stance": "亲近的朋友",
            "narrative": "聊到考试压力时对方愿意倾诉，关系更近了一些。",
            "reason": "对方主动分享压力",
        }, ensure_ascii=False)
    if "人格演化引擎" in sys_text:
        stats["reflections"] += 1
        return json.dumps({
            # 夹带旧版自由文本字段，验证反思只接受结构化增量。
            "self_narrative": "mock_reflection_narrative: 我越来越擅长倾听。",
            "traits_delta": {"empathy": 0.05, "warmth": 0.03},
            "style": "mock_reflection_style: 先共情再回应",
            "reason": "mock_reflection_reason: 多次倾听对方考试压力",
        }, ensure_ascii=False)
    if any(k in user_text for k in ("再发一遍", "再发一次", "重发", "复读", "再来一次", "再来一张")):
        return json.dumps({"type": "reply", "text": "好，再发一次～", "resend_last_media": True}, ensure_ascii=False)
    if "现在几点" in user_text or ("时间" in user_text and "tool_result" not in user_text):
        stats["tool_calls"] += 1
        return json.dumps({"type": "tool", "tool": "time_now", "args": {}}, ensure_ascii=False)
    if "你还记得" in user_text or "记得我" in user_text:
        stats["tool_calls"] += 1
        return json.dumps({"type": "tool", "tool": "memory_search",
                           "args": {"query": user_text[:40], "scope": "current"}}, ensure_ascii=False)
    return json.dumps({"type": "reply", "text": "你好呀，我是小满，刚看到消息。"}, ensure_ascii=False)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def do_POST(self):
        length = int(self.headers.get("Content-Length", "0"))
        raw = self.rfile.read(length) if length else b"{}"
        try:
            body = json.loads(raw.decode("utf-8"))
        except Exception:
            body = {}
        with lock:
            stats["requests"] += 1
            content = make_content(body)
            req_log.append({"t": time.time(), "path": self.path, "content": content})
            if len(req_log) > 200:
                del req_log[:100]
            with open(LOG_FILE, "a", encoding="utf-8") as f:
                f.write(json.dumps({"path": self.path, "req": shrink(body), "resp_content": content, "vision": has_image_request(body)}, ensure_ascii=False) + "\n")
        if "/audio/transcriptions" in self.path:
            # 语音 ASR mock（2026-11-29）：忽略 multipart 细节，返回固定转写文本；统计 asr 调用
            with lock:
                stats["asr"] += 1
            data = json.dumps({"text": ASR_MOCK_TEXT}, ensure_ascii=False).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
            return
        if self.path.endswith("/chat/completions") or "/chat/completions" in self.path:
            # 思考档位探测联调（1.7.3）：xhigh/max 返回 400，其余档位正常——
            # 验证 App「检测后只渲染有效档位」（有效 = 关/低/中/高）
            effort = body.get("reasoning_effort")
            # 对照组假档位同样 400 → 模拟「会校验档位值」的供应商（探测结果可信）
            if effort in ("xhigh", "max", "__wcai_probe_invalid__"):
                data = json.dumps({"error": {"message": "unsupported reasoning effort: " + str(effort)}}, ensure_ascii=False).encode("utf-8")
                self.send_response(400)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(data)))
                self.end_headers()
                self.wfile.write(data)
                return
            resp = {
                "id": "mock-chat",
                "object": "chat.completion",
                "model": "mock-model",
                "choices": [{"index": 0, "message": {"role": "assistant", "content": content}, "finish_reason": "stop"}],
                "usage": {"prompt_tokens": 100, "completion_tokens": 50, "total_tokens": 150},
            }
        elif "/messages" in self.path:
            resp = {
                "id": "mock-anthropic",
                "type": "message",
                "role": "assistant",
                "content": [{"type": "text", "text": content}],
                "usage": {"input_tokens": 100, "output_tokens": 50},
            }
        elif ":generateContent" in self.path or "generateContent" in self.path:
            # 思考档位验证（1.7.0）：Gemini generateContent 形状（含思考参数的请求体会被记录到日志文件）
            resp = {
                "candidates": [{"content": {"parts": [{"text": content}], "role": "model"}}],
                "usageMetadata": {"promptTokenCount": 100, "candidatesTokenCount": 50},
            }
        else:
            resp = {"ok": True, "content": content}
        data = json.dumps(resp, ensure_ascii=False).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path.startswith("/__stats"):
            data = json.dumps(stats, ensure_ascii=False).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        elif "/models" in self.path:
            # 模型页改版（2026-11-28）：模型列表联调。
            # 1) 覆盖思考档位的各家族模型名（gpt-5 → reasoning_effort；claude → thinking budget；
            #    gemini → thinkingConfig；qwen3 → enable_thinking；glm → thinking.type；deepseek → 模型级不发参数）；
            # 2) text-embedding-* 用于验证客户端的非对话模型过滤；
            # 3) Gemini 格式（/v1beta/models）返回 models[] 形状（name/inputTokenLimit/supportedGenerationMethods）。
            ids = [
                "deepseek-chat",
                "deepseek-reasoner",
                "kimi-k2",
                "gpt-5",
                "claude-sonnet-4.5",
                "gemini-2.5-flash",
                "qwen3-max",
                "glm-4.6",
                "text-embedding-mock",
            ]
            if "/v1beta/models" in self.path:
                resp = {
                    "models": [
                        {
                            "name": "models/" + i,
                            "inputTokenLimit": 1048576,
                            "supportedGenerationMethods": ["generateContent"],
                        }
                        for i in ids
                    ]
                }
            else:
                resp = {"object": "list", "data": [{"id": i, "object": "model"} for i in ids]}
            data = json.dumps(resp, ensure_ascii=False).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
        else:
            self.send_response(404)
            self.send_header("Content-Length", "0")
            self.end_headers()


class IsolatedMockServer(ThreadingHTTPServer):
    allow_reuse_address = False
    allow_reuse_port = False

    def server_bind(self):
        if hasattr(socket, "SO_EXCLUSIVEADDRUSE"):
            self.socket.setsockopt(socket.SOL_SOCKET, socket.SO_EXCLUSIVEADDRUSE, 1)
        super().server_bind()


if __name__ == "__main__":
    ready = os.environ.get("WCAI_MOCK_READY")
    bind = "127.0.0.1" if ready else os.environ.get("WCAI_MOCK_BIND", "0.0.0.0")
    server_type = IsolatedMockServer if ready else ThreadingHTTPServer
    with server_type((bind, PORT), Handler) as server:
        Path(LOG_FILE).write_text("", encoding="utf-8")
        if ready:
            Path(ready).touch()
        print(f"mock LLM listening on {bind}:{server.server_port}", flush=True)
        server.serve_forever()
