package harness;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

/** 模拟 WAuxiliary 插件宿主 + 模拟 WeChatAI App 桥接服务 */
public class MockHost {
    public static final MockHost INSTANCE = new MockHost();

    public final Map<String, String> config = new ConcurrentHashMap<>();
    public final List<Sent> sent = Collections.synchronizedList(new ArrayList<>());
    public final List<Sent> sentImages = Collections.synchronizedList(new ArrayList<>());
    /** Phase C3 测试夹具：最小 JPEG 字节（与 App 下发 media 对比） */
    public static final byte[] MOCK_MEDIA_BYTES = new byte[]{
        (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
        0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x00,
        0x00, 0x01, 0x00, 0x01, 0x00, 0x00, (byte) 0xFF, (byte) 0xD9
    };
    public final List<MockMsg> history = Collections.synchronizedList(new ArrayList<>());
    public final List<MockFriend> friends = new ArrayList<>();
    public final List<JSONObject> contactsPosts = Collections.synchronizedList(new ArrayList<>());
    public final List<MockGroup> groups = new ArrayList<>();
    public final List<String> logs = Collections.synchronizedList(new ArrayList<>());
    public final List<String> toasts = Collections.synchronizedList(new ArrayList<>());
    public final List<String> notifications = Collections.synchronizedList(new ArrayList<>());
    public final List<String> systemMsgs = Collections.synchronizedList(new ArrayList<>());
    public final Map<String, String> groupDisplayNames = new ConcurrentHashMap<>();
    public volatile RuntimeException groupDisplayError = null;

    public volatile String replyMode = "reply";
    /** P3-1 夹具：下发的媒体 md5（可设成带路径分隔符的恶意值，验证插件文件名清洗） */
    public volatile String mediaMd5 = "mockmedia001";
    public volatile int bridgePort = 18777;
    public volatile int eventCount = 0;
    public volatile int downloadImgCalls = 0;
    /** 语音 ASR（2026-11-29）：silkToMp3 mock 调用计数 */
    public volatile int silkToMp3Calls = 0;
    public volatile int voiceOutputBytes = 0;
    public volatile boolean failVoiceAfterWrite = false;
    public volatile java.util.concurrent.CountDownLatch releaseEvent;
    public volatile java.util.function.Consumer<String> afterSendText;
    public volatile int replyDelayMs = 0;
    public volatile String lastEventBody = "";
    public volatile String loginWxid = "wxid_self";
    public volatile String loginWxidAfterVoiceConversion;
    public volatile String loginWxidAfterFriendList;
    public volatile String loginWxidAfterContactsPost;
    public volatile int contactsStatus = 200;
    public volatile int contactsFailureOffset = -1;
    public volatile Long contactsGeneration = 3_000_000_001L;
    public volatile boolean friendListUnavailable = false;
    public volatile int friendListReads = 0;
    public volatile String hostVer = "8.0.71";
    public volatile String triggerMode = "all";
    public volatile String groupTriggerMode = "at_me";
    public volatile int rateLimit = 8;
    public volatile String replyPrefix = "";
    public volatile int maxParts = 2;
    private HttpServer server;

    public static class Sent {
        public final String talker;
        public final String text;
        public final long at;
        public Sent(String talker, String text) {
            this.talker = talker;
            this.text = text;
            this.at = System.currentTimeMillis();
        }
    }

    public void init() {
        friends.add(new MockFriend("wxid_friend", "张三"));
        friends.add(new MockFriend("wxid_friend2", "李四"));
        groups.add(new MockGroup("123@chatroom", "测试群"));
        history.add(new MockMsg(1001L, "wxid_friend", "wxid_friend", false, "在吗", System.currentTimeMillis() - 60000));
        history.add(new MockMsg(1002L, "wxid_friend", "wxid_self", true, "在的", System.currentTimeMillis() - 30000));
        config.put("wcai_bridge_host", "127.0.0.1");
        config.put("wcai_bridge_port", String.valueOf(bridgePort));
        config.put("wcai_bridge_token", "test-token");
    }

    public void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", bridgePort), 0);
        server.createContext("/v1/ping", this::handlePing);
        server.createContext("/v1/plugin/config", this::handleConfig);
        server.createContext("/v1/event", this::handleEvent);
        server.createContext("/v1/heartbeat", this::handleHeartbeat);
        server.createContext("/v1/contacts", this::handleContacts);
        server.setExecutor(Executors.newFixedThreadPool(2));
        server.start();
    }

    public void stopServer() {
        if (server != null) server.stop(0);
    }

    private void handlePing(HttpExchange ex) throws IOException {
        respond(ex, 200, new JSONObject()
                .put("ok", true).put("name", "WeChatAI").put("version", "1.0.0")
                .put("protocol", 1).put("engine", "ready").put("paused", false)
                .put("token_required", true).put("server_time", System.currentTimeMillis())
                .put("stats", new JSONObject().put("replies_today", 0).put("memories", 0)));
    }

    private void handleConfig(HttpExchange ex) throws IOException {
        JSONObject cfg = new JSONObject();
        cfg.put("enabled", true);
        cfg.put("trigger_mode", triggerMode);
        cfg.put("keyword", "");
        cfg.put("prefix", "");
        cfg.put("group_enabled", true);
        cfg.put("group_trigger_mode", groupTriggerMode);
        cfg.put("whitelist_users", new JSONArray());
        cfg.put("blacklist_users", new JSONArray());
        cfg.put("whitelist_groups", new JSONArray());
        cfg.put("blacklist_groups", new JSONArray());
        cfg.put("rate_limit_per_min", rateLimit);
        cfg.put("quiet_hours", "");
        cfg.put("reply_prefix", replyPrefix);
        cfg.put("max_reply_parts", maxParts);
        cfg.put("typing_hint", false);
        cfg.put("owner_wxid", loginWxid);
        cfg.put("wcai_contacts_sync_enabled", false);
        cfg.put("wcai_contacts_synced_at", Long.MAX_VALUE);
        respond(ex, 200, new JSONObject().put("ok", true).put("config", cfg));
    }

    private void handleEvent(HttpExchange ex) throws IOException {
        String body = readBody(ex);
        lastEventBody = body;
        eventCount++;
        var release = releaseEvent;
        if (release != null) {
            try { release.await(8, java.util.concurrent.TimeUnit.SECONDS); }
            catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        }
        JSONObject resp = new JSONObject();
        if ("skip".equals(replyMode)) {
            resp.put("ok", true).put("action", "skip").put("reason", "quiet_hours");
        } else if ("error".equals(replyMode)) {
            resp.put("ok", false).put("action", "error").put("code", "llm_not_configured").put("message", "mock error");
        } else if ("media-large".equals(replyMode)) {
            // 回归夹具：响应体 >1MB 且含大段 base64（对应 v1.3.2 修复的「逐字符读响应卡死 worker」）。
            // 只用于验证 Http.java 的分块字节读 + 一次性 UTF-8 解码，不放宽任何协议上限。
            int b64Len = 1_400_000; // < 插件 900,000 字符上限的 2 倍，但不用于真正发送
            StringBuilder sb = new StringBuilder(b64Len);
            while (sb.length() < b64Len) sb.append("QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVo=");
            resp.put("ok", true).put("request_id", "mock-media-large").put("action", "reply");
            JSONObject reply = new JSONObject();
            String text = "好，再发一次～";
            reply.put("text", text);
            reply.put("parts", new JSONArray().put(text));
            reply.put("delay_ms", 0);
            JSONObject media = new JSONObject();
            media.put("kind", "image");
            media.put("mime", "image/jpeg");
            media.put("md5", "mocklarge001");
            media.put("b64", sb.toString());
            reply.put("media", new JSONArray().put(media));
            resp.put("reply", reply);
            resp.put("engine", new JSONObject().put("provider", "mock").put("model", "mock").put("latency_ms", 1).put("pad", sb.toString()));
        } else if ("media-too-big".equals(replyMode)) {
            // 审查「测试缺口 6③」夹具：解码后 >700,000 字节的媒体（对应 Bridge.wcaiSendAppMedia 的字节上限）。
            // 数学事实：700,001 字节经标准 base64 = 933,336 字符 > 900,000 字符上限，因此该载荷会先被
            // b64 长度门拦截；合法 b64 在 900,000 字符上限内最多解出 675,000 字节，「解码 >700,000 字节」
            // 分支对合法 base64 输入不可达（防御性深一层）。本夹具锁定的是用户可见结果——
            // 「解码后 >700KB 的媒体绝不被发送、文字照发、不崩溃」；若未来字符上限放宽到 >933,336，
            // 同一夹具会自动落到字节门分支。与 media-large（纯重复占位串）不同，本载荷是真实形状的大文件。
            int bigLen = 700_001;
            byte[] big = new byte[bigLen];
            for (int i = 0; i < bigLen; i++) big[i] = MOCK_MEDIA_BYTES[i % MOCK_MEDIA_BYTES.length];
            String bigB64 = java.util.Base64.getEncoder().encodeToString(big);
            resp.put("ok", true).put("request_id", "mock-media-too-big").put("action", "reply");
            JSONObject reply = new JSONObject();
            String text = "好，再发一次～";
            reply.put("text", text);
            reply.put("parts", new JSONArray().put(text));
            reply.put("delay_ms", 0);
            JSONObject media = new JSONObject();
            media.put("kind", "image");
            media.put("mime", "image/jpeg");
            media.put("md5", "mocktoobig001");
            media.put("b64", bigB64);
            reply.put("media", new JSONArray().put(media));
            resp.put("reply", reply);
            resp.put("engine", new JSONObject().put("provider", "mock").put("model", "mock").put("latency_ms", 1));
        } else if ("media".equals(replyMode) || "media-bad".equals(replyMode)) {
            resp.put("ok", true).put("request_id", "mock-media").put("action", "reply");
            JSONObject reply = new JSONObject();
            String text = "好，再发一次～";
            reply.put("text", text);
            reply.put("parts", new JSONArray().put(text));
            reply.put("delay_ms", 0);
            JSONObject media = new JSONObject();
            media.put("kind", "image");
            media.put("mime", "image/jpeg");
            media.put("md5", mediaMd5);
            media.put("b64", "media-bad".equals(replyMode)
                ? "!!!not-base64!!!"
                : java.util.Base64.getEncoder().encodeToString(MOCK_MEDIA_BYTES));
            reply.put("media", new JSONArray().put(media));
            resp.put("reply", reply);
            resp.put("engine", new JSONObject().put("provider", "mock").put("model", "mock").put("latency_ms", 1));
        } else if ("multi".equals(replyMode)) {
            resp.put("ok", true).put("request_id", "mock-multi").put("action", "reply");
            JSONObject reply = new JSONObject();
            reply.put("text", "第一段第二段");
            reply.put("parts", new JSONArray().put("第一段").put("第二段"));
            reply.put("delay_ms", 0);
            resp.put("reply", reply);
            resp.put("engine", new JSONObject().put("provider", "mock").put("model", "mock").put("latency_ms", 1));
        } else {
            resp.put("ok", true).put("request_id", "mock-1").put("action", "reply");
            JSONObject reply = new JSONObject();
            String text = "你好呀，这是测试回复";
            reply.put("text", text);
            reply.put("parts", new JSONArray().put(text));
            reply.put("delay_ms", replyDelayMs);
            resp.put("reply", reply);
            resp.put("engine", new JSONObject().put("provider", "mock").put("model", "mock").put("latency_ms", 1));
        }
        respond(ex, 200, resp);
    }

    volatile String manualId = "";

    private void handleHeartbeat(HttpExchange ex) throws IOException {
        readBody(ex);
        respond(ex, 200, new JSONObject().put("ok", true).put("contacts_generation", 3_000_000_000L).put("server_time", System.currentTimeMillis()));
    }

    private void handleContacts(HttpExchange ex) throws IOException {
        JSONObject body = new JSONObject(readBody(ex));
        if (ex.getRequestURI().getPath().equals("/v1/contacts/request")) {
            respond(ex, 200, new JSONObject().put("ok", true).put("manual_id", manualId)
                    .put("contacts_generation", 3_000_000_000L));
            return;
        }
        contactsPosts.add(body);
        if (loginWxidAfterContactsPost != null) loginWxid = loginWxidAfterContactsPost;
        int offset = body.getInt("offset");
        int status = contactsFailureOffset < 0 || offset == contactsFailureOffset ? contactsStatus : 200;
        if (status != 200) {
            JSONObject error = new JSONObject().put("ok", false);
            if (status == 409) error.put("error", "stale_generation");
            else if (status == 401) error.put("code", "unauthorized");
            else if (status == 404) error.put("code", "not_found");
            else error.put("code", "internal_error");
            respond(ex, status, error);
            return;
        }
        int accepted = body.getJSONArray("contacts").length();
        JSONObject reply = new JSONObject().put("ok", true).put("accepted", accepted)
                .put("total_stored", offset + accepted);
        if (offset == 0 && contactsGeneration != null) reply.put("generation", contactsGeneration);
        respond(ex, 200, reply);
    }

    private String readBody(HttpExchange ex) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = ex.getRequestBody()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private void respond(HttpExchange ex, int code, JSONObject body) throws IOException {
        byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    public void log(String msg) {
        logs.add(msg);
    }

    public void toast(String text) {
        toasts.add(text);
        logs.add("TOAST: " + text);
    }

    public void notify(String title, String text) {
        notifications.add(title + " | " + text);
    }

    public void sendText(String talker, String content) {
        sent.add(new Sent(talker, content));
        logs.add("SEND " + talker + ": " + content);
        var callback = afterSendText;
        if (callback != null) callback.accept(talker);
    }

    public void insertSystemMsg(String talker, String content) {
        systemMsgs.add(talker + ": " + content);
    }

    public void sendImage(String talker, String sendPath) {
        sentImages.add(new Sent(talker, sendPath));
        logs.add("SEND_IMAGE " + talker + ": " + sendPath);
    }

    /** 护栏：插件若调用 WA downloadImg 会被记录（B1 断言必须为 0） */
    public void downloadImgCalled() {
        downloadImgCalls++;
        logs.add("DOWNLOAD_IMG_CALLED");
    }

    /** 语音 ASR mock（2026-11-29）：源文件存在时生成假 mp3（ff f3 帧头 + 源字节），返回 0=成功 */
    public int silkToMp3(String silkPath, String mp3Path) {
        silkToMp3Calls++;
        try {
            File sf = new File(silkPath);
            if (!sf.isFile() || sf.length() == 0) return -1;
            byte[] src = Files.readAllBytes(sf.toPath());
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            bos.write(0xFF); bos.write(0xF3); // MP3 帧头 mock
            for (int i = 0; i < src.length; i++) bos.write(src[i]);
            try (FileOutputStream fos = new FileOutputStream(mp3Path)) {
                if (voiceOutputBytes > 0) fos.write(new byte[voiceOutputBytes]);
                else fos.write(bos.toByteArray());
            }
            if (loginWxidAfterVoiceConversion != null) loginWxid = loginWxidAfterVoiceConversion;
            return failVoiceAfterWrite ? -3 : 0;
        } catch (Exception e) {
            return -2;
        }
    }

    public List<MockMsg> queryHistory(String talker, long start, boolean asc, int count) {
        List<MockMsg> out = new ArrayList<>();
        synchronized (history) {
            for (MockMsg m : history) {
                if (m.talker.equals(talker)) out.add(m);
            }
        }
        if (out.size() > count) out = out.subList(out.size() - count, out.size());
        return out;
    }

    public List<MockFriend> getFriendList() {
        friendListReads++;
        if (loginWxidAfterFriendList != null) loginWxid = loginWxidAfterFriendList;
        return friendListUnavailable ? null : friends;
    }
    public List<MockGroup> getGroupList() { return groups; }

    public String getFriendRemark(String wxid) {
        for (MockFriend f : friends) if (f.wxid.equals(wxid)) return f.getRemark();
        return "";
    }

    public String getFriendNick(String wxid) {
        for (MockFriend f : friends) if (f.wxid.equals(wxid)) return f.name;
        return "";
    }

    public String getFriendDisplay(String wxid, String room) {
        RuntimeException err = groupDisplayError;
        if (err != null) throw err;
        if (room != null && !room.isEmpty()) {
            String key = room + "\u0000" + wxid;
            if (groupDisplayNames.containsKey(key)) return groupDisplayNames.get(key);
            return getFriendNick(wxid);
        }
        String r = getFriendRemark(wxid);
        return (r != null && !r.isEmpty()) ? r : getFriendNick(wxid);
    }

    public int getGroupMemberCount(String room) { return 42; }

    public String getString(String key, String def) { return config.getOrDefault(key, def); }
    public boolean getBoolean(String key, boolean def) {
        String v = config.get(key);
        return v == null ? def : Boolean.parseBoolean(v);
    }
    public int getInt(String key, int def) {
        try { return Integer.parseInt(config.get(key)); } catch (Exception e) { return def; }
    }
    public long getLong(String key, long def) {
        try { return Long.parseLong(config.get(key)); } catch (Exception e) { return def; }
    }
    public void put(String key, String value) { config.put(key, value); }
}
