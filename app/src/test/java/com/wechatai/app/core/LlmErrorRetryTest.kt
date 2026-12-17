package com.wechatai.app.core

import com.wechatai.app.core.agent.AgentEngine
import com.wechatai.app.core.agent.Clock
import com.wechatai.app.core.config.AgentConfig
import com.wechatai.app.core.config.AppSettings
import com.wechatai.app.core.config.ProviderConfig
import com.wechatai.app.core.llm.HttpResponse
import com.wechatai.app.core.llm.LlmClientFactory
import com.wechatai.app.core.llm.LlmException
import com.wechatai.app.core.llm.LlmMessage
import com.wechatai.app.core.llm.LlmRequest
import com.wechatai.app.core.llm.LlmTransport
import com.wechatai.app.core.llm.RequestBudget
import com.wechatai.app.core.llm.UrlConnectionTransport
import com.wechatai.app.core.llm.errorFromHttp
import com.wechatai.app.core.bridge.AccountPairing
import com.wechatai.app.core.memory.InMemoryAgentStore
import com.wechatai.app.core.model.ChatEvent
import com.wechatai.app.core.model.StoredMessage
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class LlmErrorRetryTest {

    private fun settings(model: String = "deepseek-flash"): AppSettings = AppSettings(
        paused = false,
        provider = ProviderConfig(
            type = ProviderConfig.TYPE_OPENAI,
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            apiKey = "sk-test",
            model = model,
        ),
        agent = AgentConfig(autoReplyEnabled = true),
    )

    private fun event(text: String = "你好", id: String = "evt-1"): ChatEvent = ChatEvent(
        eventId = id,
        msgId = 100L,
        talker = "wxid_friend",
        sender = "wxid_friend",
        senderName = "小李",
        isGroup = false,
        msgType = "text",
        text = text,
        createTime = 1_700_000_100_000L,
        loginWxid = "wxid_me",
    )

    // ---------- 1. UrlConnectionTransport 读取有界 errorStream ----------

    @Test
    fun urlConnectionTransportReadsBoundedErrorBodyOnNon2xx() {
        val smallJson = """{"error":{"type":"invalid_request_error","code":"content_filter","message":"Content Exists Risk"}}"""
        val bigHtml = "<html><body>" + "x".repeat(8_000) + "</body></html>"

        fun serveOnce(statusLine: String, body: String): HttpResponse {
            val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
            val peer = FutureTask {
                server.accept().use { socket ->
                    socket.soTimeout = 3_000
                    val reader = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                    while (reader.readLine()?.isNotEmpty() == true) Unit
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val header = "HTTP/1.1 $statusLine\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().apply {
                        write(header.toByteArray(Charsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            }
            thread(isDaemon = true, name = "llm-err-fixture") { peer.run() }
            try {
                val resp = UrlConnectionTransport().post(
                    "http://127.0.0.1:${server.localPort}/v1/chat/completions",
                    emptyMap(),
                    "{}",
                    2_000L,
                    5_000L,
                )
                peer.get(5, TimeUnit.SECONDS)
                return resp
            } finally {
                server.close()
            }
        }

        val r400 = serveOnce("400 Bad Request", smallJson)
        assertEquals(400, r400.code)
        assertEquals(smallJson, r400.body)
        val err400 = errorFromHttp(r400)
        assertEquals(400, err400.httpCode)
        assertTrue(err400.message.orEmpty().contains("HTTP 400"))
        assertTrue(err400.message.orEmpty().contains("invalid_request_error"))
        assertTrue(err400.message.orEmpty().contains("content_filter"))

        val r502 = serveOnce("502 Bad Gateway", bigHtml)
        assertEquals(502, r502.code)
        assertTrue("超过 4KB 应被安全截断", r502.body.toByteArray(Charsets.UTF_8).size <= 4_096)
        val err502 = errorFromHttp(r502)
        assertEquals(502, err502.httpCode)
        assertTrue(err502.message.orEmpty().contains("HTTP 502"))
        assertEquals("", err502.upstreamDetail)
    }

    // ---------- 2. errorFromHttp 分类与脱敏 ----------

    @Test
    fun errorFromHttpExtractsSafeDetailWithoutLeakingSecrets() {
        val cases = listOf(
            HttpResponse(400, """{"error":{"type":"invalid_request_error","message":"Content Exists Risk"}}""") to listOf("HTTP 400", "invalid_request_error", "content_filter"),
            HttpResponse(402, """{"error":{"message":"Insufficient Balance"}}""") to listOf("HTTP 402", "余额不足", "insufficient_balance"),
            HttpResponse(429, """{"error":{"code":"rate_limit_exceeded","message":"Rate limit reached"}}""") to listOf("HTTP 429", "rate_limit_exceeded"),
            HttpResponse(503, """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""") to listOf("HTTP 503", "overloaded_error"),
            HttpResponse(429, """{"error":{"status":"RESOURCE_EXHAUSTED","message":"Quota exceeded"}}""") to listOf("HTTP 429", "RESOURCE_EXHAUSTED"),
        )
        for ((resp, expected) in cases) {
            val msg = errorFromHttp(resp).message.orEmpty()
            expected.forEach { token ->
                assertTrue("[$msg] should contain [$token]", msg.contains(token))
            }
        }
        val overloadedMsg = errorFromHttp(
            HttpResponse(503, """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}"""),
        ).message.orEmpty()
        assertFalse("不应重复附加 overloaded 标签: $overloadedMsg", overloadedMsg.contains("overloaded_error, overloaded"))

        val secret = "SYNTHETIC_SECRET_VALUE"
        val secretKey = "sk-1234567890abcdef"
        val leakBody = """{"error":{"type":"$secretKey","code":"$secret","message":"bad $secret $secretKey"},"type":"bearer_token","message":"$secret"}"""
        val redacted = errorFromHttp(HttpResponse(401, leakBody))
        assertTrue(redacted.message.orEmpty().contains("HTTP 401"))
        assertTrue(redacted.message.orEmpty().contains("invalid api key"))
        assertFalse(redacted.message.orEmpty().contains(secret))
        assertFalse(redacted.message.orEmpty().contains(secretKey))
        assertFalse(redacted.upstreamDetail.contains(secret))
        assertFalse(redacted.upstreamDetail.contains(secretKey))

        val html502 = errorFromHttp(HttpResponse(502, "<html><body>Bad Gateway</body></html>"))
        assertEquals("HTTP 502: 上游服务错误", html502.message)
        assertEquals("", html502.upstreamDetail)
    }

    // ---------- 3. AgentEngine 瞬时 429/5xx 单次重试与日志 ----------

    @Test
    fun retriesOnceOnTransient429ThenSucceeds() {
        val transport = ScriptedTransport()
        var calls = 0
        transport.responder = ScriptedTransport.Responder { _, _ ->
            calls++
            if (calls == 1) HttpResponse(429, """{"error":{"code":"rate_limit_exceeded","message":"Too many requests"}}""")
            else ScriptedTransport.openAiText("""{"type":"reply","text":"在的"}""")
        }
        val logs = ArrayList<String>()
        val sleeps = ArrayList<Long>()
        val engine = AgentEngine(
            InMemoryAgentStore(),
            Clock { 1_700_000_100_000L },
            transport,
            logger = { logs.add(it) },
            retryBackoffMs = 1L,
            retrySleep = { sleeps.add(it) },
        )
        val reply = engine.handleEvent(event(), settings())
        assertEquals("reply", reply.action)
        assertEquals(listOf("在的"), reply.parts)
        assertEquals(2, transport.requests.size)
        assertEquals(listOf(1L), sleeps)
        assertTrue(logs.any { it.contains("模型调用瞬时失败") && it.contains("HTTP 429") && it.contains("rate_limit_exceeded") })
    }

    @Test
    fun retriesOnceOnTransient503ThenSucceeds() {
        val transport = ScriptedTransport()
        var calls = 0
        transport.responder = ScriptedTransport.Responder { _, _ ->
            calls++
            if (calls == 1) HttpResponse(503, """{"error":{"type":"overloaded_error","message":"Overloaded"}}""")
            else ScriptedTransport.openAiText("""{"type":"reply","text":"刚卡了一下"}""")
        }
        val logs = ArrayList<String>()
        val engine = AgentEngine(
            InMemoryAgentStore(),
            Clock { 1_700_000_100_000L },
            transport,
            logger = { logs.add(it) },
            retryBackoffMs = 1L,
            retrySleep = {},
        )
        val reply = engine.handleEvent(event(), settings())
        assertEquals("reply", reply.action)
        assertEquals(2, transport.requests.size)
        assertTrue(logs.any { it.contains("模型调用瞬时失败") && it.contains("HTTP 503") && it.contains("overloaded_error") })
    }

    @Test
    fun persistent500StopsAfterOneRetryAndLogsError() {
        val transport = ScriptedTransport()
        transport.responder = ScriptedTransport.Responder { _, _ ->
            HttpResponse(500, """{"error":{"type":"server_error","message":"internal issue"}}""")
        }
        val logs = ArrayList<String>()
        val sleeps = ArrayList<Long>()
        val engine = AgentEngine(
            InMemoryAgentStore(),
            Clock { 1_700_000_100_000L },
            transport,
            logger = { logs.add(it) },
            retryBackoffMs = 1L,
            retrySleep = { sleeps.add(it) },
        )
        val reply = engine.handleEvent(event(), settings())
        assertEquals("error", reply.action)
        assertEquals("llm_error", reply.code)
        assertEquals(2, transport.requests.size)
        assertEquals(listOf(1L), sleeps)
        assertTrue(logs.any { it.contains("模型调用瞬时失败") && it.contains("HTTP 500") })
        assertTrue(logs.any { it.contains("模型调用失败(deepseek-flash)") && it.contains("code=llm_error") && it.contains("HTTP 500") && it.contains("server_error") })
    }

    @Test
    fun doesNotRetryNonTransient4xxAndNeverLeaksMessageSecret() {
        val secret = "SECRET_PROMPT_LEAK_GUARD"
        val bodies = listOf(
            HttpResponse(400, """{"error":{"type":"invalid_request_error","message":"Content Exists Risk $secret"}}"""),
            HttpResponse(401, """{"error":{"message":"bad auth $secret"}}"""),
            HttpResponse(402, """{"error":{"message":"Insufficient Balance $secret"}}"""),
        )
        val expectedTokens = listOf("content_filter", "invalid api key", "insufficient_balance")
        for ((idx, resp) in bodies.withIndex()) {
            val transport = ScriptedTransport().apply {
                responder = ScriptedTransport.Responder { _, _ -> resp }
            }
            val logs = ArrayList<String>()
            val sleeps = ArrayList<Long>()
            val engine = AgentEngine(
                InMemoryAgentStore(),
                Clock { 1_700_000_100_000L },
                transport,
                logger = { logs.add(it) },
                retryBackoffMs = 1L,
                retrySleep = { sleeps.add(it) },
            )
            val reply = engine.handleEvent(event(id = "evt-4xx-$idx"), settings())
            assertEquals("error", reply.action)
            assertEquals(1, transport.requests.size)
            assertTrue("非 429/5xx 不得重试", sleeps.isEmpty())
            assertFalse(reply.message.orEmpty().contains(secret))
            assertFalse(logs.any { it.contains(secret) })
            assertTrue("日志应包含 ${expectedTokens[idx]}: $logs", logs.any { it.contains("模型调用失败") && it.contains("HTTP ${resp.code}") && it.contains(expectedTokens[idx]) })
        }
    }

    @Test
    fun doesNotRetryTimeoutOrNetworkErrorAndLogsCode() {
        for (err in listOf(
            LlmException("timeout", "网络请求超时"),
            LlmException("network_error", "无法完成网络请求"),
        )) {
            val transport = object : LlmTransport {
                var count = 0
                override fun post(url: String, headers: Map<String, String>, body: String, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse {
                    count++
                    throw err
                }
                override fun get(url: String, headers: Map<String, String>, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse = HttpResponse(200, "{}")
            }
            val logs = ArrayList<String>()
            val engine = AgentEngine(
                InMemoryAgentStore(),
                Clock { 1_700_000_100_000L },
                transport,
                logger = { logs.add(it) },
                retryBackoffMs = 1L,
                retrySleep = {},
            )
            val reply = engine.handleEvent(event(id = "evt-${err.code}"), settings())
            assertEquals("error", reply.action)
            assertEquals(err.code, reply.code)
            assertEquals(1, transport.count)
            assertTrue(logs.any { it.contains("模型调用失败(deepseek-flash)") && it.contains("code=${err.code}") })
        }
    }

    @Test
    fun skipsRetryWhenRemainingBudgetIsTooLow() {
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ -> HttpResponse(503, "{}") }
        }
        val logs = ArrayList<String>()
        val sleeps = ArrayList<Long>()
        val engine = AgentEngine(
            InMemoryAgentStore(),
            Clock { 1_700_000_100_000L },
            transport,
            logger = { logs.add(it) },
            retryBackoffMs = 1L,
            retrySleep = { sleeps.add(it) },
        )
        val reply = RequestBudget.limit(2_000L) {
            engine.handleEvent(event(), settings())
        }
        assertEquals("error", reply.action)
        assertEquals(1, transport.requests.size)
        assertTrue("预算不足时不得 sleep 或重试", sleeps.isEmpty())
        assertTrue(logs.any { it.contains("剩余预算不足跳过重试") })
        assertTrue(logs.any { it.contains("模型调用失败") && it.contains("HTTP 503") })
    }

    @Test
    fun skipsRetryWhenPausedAfterFirstFailure() {
        var active = true
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ ->
                active = false // 首次调用发起后被暂停
                HttpResponse(503, "{}")
            }
        }
        val sleeps = ArrayList<Long>()
        val engine = AgentEngine(
            InMemoryAgentStore(),
            Clock { 1_700_000_100_000L },
            transport,
            retryBackoffMs = 1L,
            retrySleep = { sleeps.add(it) },
        )
        val reply = engine.handleEvent(event(), settings()) { active }
        assertEquals(1, transport.requests.size)
        assertTrue("暂停后不得重试", sleeps.isEmpty())
        assertTrue(reply.action == "error" || reply.action == "skip")
    }

    // ---------- 4. 裁剪历史开头 assistant 消息与回复时间戳保序 ----------

    @Test
    fun openAiClientDropsLeadingAssistantMessages() {
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ -> ScriptedTransport.openAiText("ok") }
        }
        val client = LlmClientFactory.create(settings().provider, transport)
        client.chat(
            LlmRequest(
                system = "sys",
                messages = listOf(
                    LlmMessage(LlmMessage.ASSISTANT, "a1"),
                    LlmMessage(LlmMessage.ASSISTANT, "a2"),
                    LlmMessage(LlmMessage.USER, "u1"),
                    LlmMessage(LlmMessage.ASSISTANT, "a3"),
                    LlmMessage(LlmMessage.USER, "u2"),
                ),
            )
        )
        val roles1 = JSONObject(transport.requests.last()).getJSONArray("messages").let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it).getString("role") }
        }
        assertEquals(listOf("system", "user", "assistant", "user"), roles1)

        client.chat(
            LlmRequest(
                system = "sys",
                messages = listOf(
                    LlmMessage(LlmMessage.USER, "u1"),
                    LlmMessage(LlmMessage.ASSISTANT, "a1"),
                    LlmMessage(LlmMessage.USER, "u2"),
                ),
            )
        )
        val roles2 = JSONObject(transport.requests.last()).getJSONArray("messages").let { arr ->
            (0 until arr.length()).map { arr.getJSONObject(it).getString("role") }
        }
        assertEquals(listOf("system", "user", "assistant", "user"), roles2)
    }

    @Test
    fun agentEngineDropsLeadingAssistantHistoryAndOrdersReplyAfterInbound() {
        val store = InMemoryAgentStore()
        AccountPairing.confirmLegacyPairing(store, "wxid_me")
        // 模拟窗口起点恰好落在两条 assistant 上
        store.appendMessages(
            listOf(
                StoredMessage(talker = "wxid_friend", sender = "self", senderName = "小满", isSelf = true, text = "旧回复1", createTime = 1_700_000_000_000L),
                StoredMessage(talker = "wxid_friend", sender = "self", senderName = "小满", isSelf = true, text = "旧回复2", createTime = 1_700_000_000_100L),
            )
        )
        val transport = ScriptedTransport().apply {
            responder = ScriptedTransport.Responder { _, _ ->
                ScriptedTransport.openAiText("""{"type":"reply","text":"收到"}""")
            }
        }
        // 设备时钟比入站消息服务端时间慢 500ms
        val engine = AgentEngine(store, Clock { 1_700_000_000_000L }, transport)
        val inboundTime = 1_700_000_000_500L
        val reply = engine.handleEvent(event("现在正常吗", id = "evt-order").copy(createTime = inboundTime), settings())
        assertEquals("reply", reply.action)

        val msgs = JSONObject(transport.requests.last()).getJSONArray("messages")
        assertEquals("system", msgs.getJSONObject(0).getString("role"))
        assertEquals("user", msgs.getJSONObject(1).getString("role"))
        assertTrue(msgs.getJSONObject(1).getString("content").contains("现在正常吗"))

        val stored = store.recentMessages("wxid_friend", 10)
        val inboundRow = stored.last { !it.isSelf }
        val replyRow = stored.last { it.isSelf }
        assertTrue("回复时间应严格晚于入站消息: ${replyRow.createTime} vs ${inboundRow.createTime}", replyRow.createTime > inboundRow.createTime)

        // 紧凑 promptBudget 触发 PromptBuilder.boundMessages 在历史中间截断时，首条非 system 仍必须是 user
        store.appendMessages(
            listOf(
                StoredMessage(talker = "wxid_friend", sender = "wxid_friend", senderName = "小李", isSelf = false, text = "长历史".repeat(200), createTime = 1_700_000_001_000L),
                StoredMessage(talker = "wxid_friend", sender = "self", senderName = "小满", isSelf = true, text = "短回复", createTime = 1_700_000_001_500L),
            )
        )
        val tight = settings().let {
            it.copy(agent = it.agent.copy(maxPromptChars = 2_400))
        }
        val replyTight = engine.handleEvent(event("预算裁剪后呢", id = "evt-tight").copy(createTime = 1_700_000_002_000L), tight)
        assertEquals("reply", replyTight.action)
        val tightMsgs = JSONObject(transport.requests.last()).getJSONArray("messages")
        assertEquals("system", tightMsgs.getJSONObject(0).getString("role"))
        assertEquals("user", tightMsgs.getJSONObject(1).getString("role"))
    }

    @Test
    fun clientForCacheKeyIncludesTimeoutMs() {
        val observedReadTimeouts = ArrayList<Long>()
        val spy = object : LlmTransport {
            override fun post(url: String, headers: Map<String, String>, jsonBody: String, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse {
                observedReadTimeouts.add(readTimeoutMs)
                return HttpResponse(200, """{"choices":[{"message":{"content":"{\"type\":\"reply\",\"text\":\"ok\"}"}}]}""")
            }

            override fun get(url: String, headers: Map<String, String>, connectTimeoutMs: Long, readTimeoutMs: Long): HttpResponse =
                HttpResponse(200, "{}")
        }
        val store = InMemoryAgentStore()
        val engine = AgentEngine(store, Clock { 1_700_000_100_000L }, spy)
        val cfg1 = settings().let { it.copy(provider = it.provider.copy(timeoutMs = 15_000L)) }
        val cfg2 = settings().let { it.copy(provider = it.provider.copy(timeoutMs = 45_000L)) }
        assertEquals("reply", engine.handleEvent(event(id = "evt-to-1"), cfg1).action)
        assertEquals("reply", engine.handleEvent(event(id = "evt-to-2"), cfg2).action)
        assertEquals(listOf(15_000L, 45_000L), observedReadTimeouts)
    }
}
