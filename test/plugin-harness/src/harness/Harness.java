package harness;

import bsh.Interpreter;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** WeChatAI WAuxiliary 插件 JVM 仿真测试 */
public class Harness {
    static final MockHost host = MockHost.INSTANCE;
    static Interpreter interp;
    /** 插件缓存目录（注入 cacheDir 的同源副本，供断言文件未逃逸） */
    static String cacheDir = "";
    public static final class MockContext {
        private final File filesDir;

        MockContext(Path filesDir) { this.filesDir = filesDir.toFile(); }
        public File getFilesDir() { return filesDir; }
        public Object getSystemService(String name) { return null; }
        final AtomicInteger wakeCalls = new AtomicInteger();
        volatile CountDownLatch releaseWake;
        public void sendBroadcast(android.content.Intent intent) {
            wakeCalls.incrementAndGet();
            CountDownLatch release = releaseWake;
            if (release != null) {
                try { release.await(10, TimeUnit.SECONDS); }
                catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }
        }
    }

    static int passed = 0;
    static final List<String> failures = new ArrayList<>();
    static long msgIdSeq = 2000L;

    public static void main(String[] args) {
        int code = 1;
        try {
            code = run(args);
        } catch (Throwable t) {
            System.out.println("HARNESS_EXCEPTION: " + t);
            t.printStackTrace(System.out);
        } finally {
            System.out.flush();
            System.exit(code);
        }
    }

    static int run(String[] args) throws Exception {
        Path pluginDir = Paths.get(args.length > 0 ? args[0] : "../../plugin/WeChatAI").toAbsolutePath().normalize();
        Path preludeFile = Paths.get(args.length > 1 ? args[1] : "mock_prelude.bsh").toAbsolutePath().normalize();
        String mode = args.length > 2 ? args[2] : "mock";
        int port = args.length > 3 ? Integer.parseInt(args[3]) : 18777;
        String token = args.length > 4 ? args[4] : "test-token";
        boolean realMode = "real".equals(mode);
        host.bridgePort = port;
        host.rateLimit = 100;
        host.init();
        List<MockFriend> defaultFriends = List.copyOf(host.friends);
        if (!realMode) seedContactDirectory();
        host.config.put("wcai_bridge_port", String.valueOf(port));
        host.config.put("wcai_bridge_token", token);
        if (!realMode) {
            host.startServer();
            Thread.sleep(300);
        }

        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8");
        interp = new Interpreter(new StringReader(""), out, out, false);
        WaRuntime runtime = new WaRuntime(interp, pluginDir);
        interp.set("__host", host);
        interp.set("__runtime", runtime);
        interp.set("pluginDir", pluginDir.toString());
        cacheDir = Files.createTempDirectory("wcai-cache").toString();
        interp.set("cacheDir", cacheDir);

        String prelude = new String(Files.readAllBytes(preludeFile), StandardCharsets.UTF_8);
        interp.eval(prelude, interp.getNameSpace());
        Properties info = new Properties();
        try (Reader reader = Files.newBufferedReader(pluginDir.resolve("info.prop"), StandardCharsets.UTF_8)) {
            info.load(reader);
        }
        interp.set("pluginVersion", info.getProperty("version", "unknown").trim());
        Path fixtureRoot = Paths.get(cacheDir).resolve("users");
        Path cloneFiles = Files.createDirectories(fixtureRoot.resolve("999/com.tencent.mm/files"));
        Path mainFiles = Files.createDirectories(fixtureRoot.resolve("0/com.tencent.mm/files"));
        Path mainMmRoot = Files.createDirectories(mainFiles.resolveSibling("MicroMsg"));
        File mockMmRoot = Files.createDirectories(cloneFiles.resolveSibling("MicroMsg")).toFile();
        MockContext context = new MockContext(cloneFiles);
        interp.set("hostContext", context);
        runtime.evalFile("main.java");
        interp.eval("onLoad();", interp.getNameSpace());

        // 1. onLoad 后应自动从 App 同步配置并上报心跳
        boolean synced = waitUntil(() -> host.logs.stream().anyMatch(l -> l.contains("已从 App 同步配置")), 8000);
        check("onLoad 自动同步配置", synced);
        boolean heartbeat = waitUntil(() -> host.logs.stream().anyMatch(l -> l.contains("心跳") || host.config.containsKey("wcai_last_sync_at")), 8000);
        check("onLoad 上报心跳/同步时间", heartbeat);
        if (realMode) {
            // The config timestamp precedes the heartbeat and directory upload on the same worker.
            // Verify those requests separately before starting the first message latency check.
            check("真实桥接首次心跳及通讯录同步成功",
                    waitUntil(() -> host.getLong("wcai_contacts_synced_at", 0) > 0, 16000));
        } else {
            checkContactSync(defaultFriends);
        }

        // 2. 私聊消息触发回复
        host.sent.clear();
        if (!realMode) host.replyDelayMs = 220;
        deliver(msg("wxid_friend", "wxid_friend", false, false, "在吗？", false));
        boolean replied = waitUntil(() -> host.sent.size() >= 1, 8000);
        host.replyDelayMs = 0;
        check("私聊消息触发自动回复", replied);
        if (replied) {
            check("回复内容来自桥接响应", host.sent.get(0).text.contains(realMode ? "小满" : "你好呀"));
            check("回复发往正确会话", "wxid_friend".equals(host.sent.get(0).talker));
            if (!realMode) {
                JSONObject ev = new JSONObject(host.lastEventBody);
                String id = ev.getString("request_id");
                String prefix = "reply_timing request_id=" + id + " stage=";
                check("队列、桥接和发送使用事件中的同一个随机请求 ID",
                        id.matches("req-[a-f0-9-]{36}") && waitUntil(() -> host.logs.stream().anyMatch(
                            line -> line.startsWith(prefix + "plugin_send_text duration_ms=")), 1000)
                        && List.of("plugin_queue", "plugin_bridge_http").stream().allMatch(stage ->
                            host.logs.stream().anyMatch(line -> line.startsWith(prefix + stage + " duration_ms="))));
                long delay = host.logs.stream().filter(line -> line.startsWith(prefix + "plugin_send_wait duration_ms="))
                        .mapToLong(line -> Long.parseLong(line.substring(line.lastIndexOf('=') + 1))).findFirst().orElse(-1);
                check("实测发送等待计入已知的 220 毫秒", delay >= 215 && delay < 2000);
                check("事件包含 talker", "wxid_friend".equals(ev.getJSONObject("message").optString("talker")));
                check("事件包含历史消息", ev.optJSONArray("history") != null && ev.getJSONArray("history").length() >= 1);
            }
        }

        // 3. 群聊未 @ 我 → 不回复
        host.sent.clear();
        deliver(msg("123@chatroom", "wxid_friend", false, true, "大家好", false));
        Thread.sleep(1500);
        check("群聊未@我时不回复", host.sent.isEmpty());

        // 4. 群聊 @我 → 回复并带 AtWx
        host.sent.clear();
        deliver(msg("123@chatroom", "wxid_friend", false, true, "@我 在吗", true));
        boolean groupReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("群聊@我时触发回复", groupReplied);
        if (groupReplied) {
            check("群聊回复带 AtWx", host.sent.get(0).text.startsWith("[AtWx=wxid_friend]"));
        }

        // 5. 命令：/ai status
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_self", true, false, "/ai status", false));
        boolean statusSent = waitUntil(() -> host.sent.size() >= 1, 5000);
        check("命令 /ai status 有响应", statusSent);
        if (statusSent) check("状态命令返回状态信息", host.sent.get(0).text.contains("WeChatAI 状态"));

        // 6. 开关命令
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_self", true, false, "/ai off", false));
        waitUntil(() -> host.sent.size() >= 1, 5000);
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "再来一条", false));
        Thread.sleep(1500);
        check("/ai off 后不回复", host.sent.isEmpty());
        deliver(msg("wxid_friend", "wxid_self", true, false, "/ai on", false));
        waitUntil(() -> host.sent.size() >= 1, 5000);

        // 7. 会话级暂停
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_self", true, false, "/ai mute", false));
        waitUntil(() -> host.sent.size() >= 1, 5000);
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "被静音了吗", false));
        Thread.sleep(1500);
        check("/ai mute 后本会话不回复", host.sent.isEmpty());
        deliver(msg("wxid_friend", "wxid_self", true, false, "/ai unmute", false));
        waitUntil(() -> host.sent.size() >= 1, 5000);

        // 8. 静默时段
        Calendar.minuteOfDay = 12 * 60;
        interp.set("wcaiQuietHours", "00:00-23:59");
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "静默时段的消息", false));
        Thread.sleep(1500);
        check("静默时段不回复", host.sent.isEmpty());
        interp.set("wcaiQuietHours", "");
        Calendar.minuteOfDay = -1;

        // 9. skip / error 响应（仅 mock 模式）
        if (!realMode) {
        host.replyMode = "skip";
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "skip测试", false));
        waitUntil(() -> host.eventCount > 0, 5000);
        Thread.sleep(800);
        check("App 返回 skip 时不发送", host.sent.isEmpty());
        host.replyMode = "error";
        host.notifications.clear();
        host.sent.clear();
        int logBefore = host.logs.size();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "error测试", false));
        boolean loggedErr = waitUntil(() -> {
            synchronized (host.logs) {
                return host.logs.subList(logBefore, host.logs.size()).stream()
                    .anyMatch(l -> l.contains("WeChatAI 提示: 请在 WeChatAI App 中配置大模型"));
            }
        }, 5000);
        check("App 返回错误时不调用宿主 notify 避免崩溃且写入日志", loggedErr && host.notifications.isEmpty() && host.sent.isEmpty());
        host.replyMode = "reply";
        int sentBeforeRecovery = host.sent.size();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "error后恢复测试", false));
        waitUntil(() -> host.sent.size() > sentBeforeRecovery, 5000);
        check("error 提示后 worker 线程继续正常回复", host.sent.size() > sentBeforeRecovery);
        }

        // 10. 多段回复 + 回复前缀（仅 mock 模式）
        if (!realMode) {
        host.replyMode = "multi";
        interp.set("wcaiMaxParts", 1);
        int beforeLimited = host.eventCount;
        host.sent.clear();
        deliver(msg("wxid_cap", "wxid_cap", false, false, "发送上限", false));
        deliver(msg("wxid_cap_next", "wxid_cap_next", false, false, "发送上限后的标记", false));
        check("每条事件只 POST 一次且发送分段受配置限制",
            waitUntil(() -> sentTo("wxid_cap_next") == 1, 8000)
                && host.eventCount == beforeLimited + 2 && sentTo("wxid_cap") == 1);
        interp.set("wcaiMaxParts", 2);
        interp.set("wcaiReplyPrefix", "[AI] ");
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "多段", false));
        boolean multi = waitUntil(() -> host.sent.size() >= 2, 8000);
        check("多段回复分条发送", multi);
        if (multi) {
            check("回复前缀生效", host.sent.get(0).text.startsWith("[AI] 第一段"));
            check("第二段内容正确", host.sent.get(1).text.endsWith("第二段"));
        }
        interp.set("wcaiReplyPrefix", "");
        host.replyMode = "reply";
        }

        // 14. Phase C3：App 随回复下发媒体 → 插件写入缓存并调用 WA sendImage
        if (!realMode) {
        host.replyMode = "media";
        host.sent.clear();
        host.sentImages.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "重发媒体", false));
        boolean mediaTextSent = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("媒体回复文字仍发送", mediaTextSent);
        boolean mediaSent = waitUntil(() -> host.sentImages.size() >= 1, 8000);
        check("媒体回复触发 sendImage", mediaSent);
        if (mediaSent) {
            check("媒体回复发往正确会话", "wxid_friend".equals(host.sentImages.get(0).talker));
            java.io.File sentFile = new java.io.File(host.sentImages.get(0).text);
            check("媒体文件已写入插件缓存", sentFile.isFile());
            boolean bytesOk = false;
            try {
                bytesOk = java.util.Arrays.equals(java.nio.file.Files.readAllBytes(sentFile.toPath()), MockHost.MOCK_MEDIA_BYTES);
            } catch (Throwable t) {}
            check("媒体文件字节与下发一致", bytesOk);
            check("重发媒体日志存在", host.logs.stream().anyMatch(l -> l.contains("已重发媒体")));
        }
        // 非法 base64：不发送、不崩溃、文字仍发送
        host.replyMode = "media-bad";
        host.sent.clear();
        int imagesBefore = host.sentImages.size();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "重发坏媒体", false));
        boolean badTextSent = waitUntil(() -> host.sent.size() >= 1, 8000);
        Thread.sleep(800);
        check("非法媒体时文字仍发送", badTextSent);
        check("非法媒体时不调用 sendImage", host.sentImages.size() == imagesBefore);
        host.replyMode = "reply";
        }

        // 14c. P3-1：媒体文件名清洗——md5 来自桥接响应，不得影响写入路径
        if (!realMode) {
        String evilMd5 = "../../evil dir/a b\\c:d*e?.png";
        host.replyMode = "media";
        host.mediaMd5 = evilMd5;
        host.sent.clear();
        int beforeEvil = host.sentImages.size();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "重发恶意文件名媒体", false));
        waitUntil(() -> host.sent.size() >= 1, 8000);
        boolean evilSent = waitUntil(() -> host.sentImages.size() > beforeEvil, 8000);
        check("P3-1 恶意 md5 仍能发送", evilSent);
        if (evilSent) {
            String sentPath = host.sentImages.get(host.sentImages.size() - 1).text;
            java.io.File sentFile = new java.io.File(sentPath);
            String name = sentFile.getName();
            // 文件名只能包含 [0-9a-zA-Z_-] 与前后缀/扩展名
            boolean onlySafe = true;
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || c == '_' || c == '-' || c == '.';
                if (!ok) { onlySafe = false; break; }
            }
            check("P3-1 文件名不含路径分隔符/特殊字符", onlySafe);
            check("P3-1 文件名无目录穿越", name.indexOf("..") < 0 && name.indexOf("/") < 0 && name.indexOf("\\") < 0);
            // 必须仍写在插件 cacheDir 下，不能逃逸
            check("P3-1 文件仍在插件缓存目录内", sentFile.getParentFile() != null
                && sentFile.getParentFile().getAbsolutePath().equals(new java.io.File(cacheDir).getAbsolutePath()));
            check("P3-1 已清洗的 md5 片段出现在文件名里", name.startsWith("wcai_send_") && name.indexOf("evil") >= 0);
        }
        host.mediaMd5 = "mockmedia001";
        host.replyMode = "reply";
        }

        // 14d. P3-2：wcai_send_* 清理——删旧留新、数量上限、不误删其它文件
        if (!realMode) {
        java.io.File cdir = new java.io.File(cacheDir);
        // 造 3 个「很旧」的 wcai_send_*（mtime 设为 30 天前）+ 1 个无关文件
        long oldTs = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000;
        String[] oldNames = { "wcai_send_old1.png", "wcai_send_old2.png", "wcai_send_old3.png" };
        for (String n : oldNames) {
            java.io.File f = new java.io.File(cdir, n);
            java.nio.file.Files.write(f.toPath(), new byte[]{1, 2, 3});
            f.setLastModified(oldTs);
        }
        java.io.File unrelated = new java.io.File(cdir, "wcai_trace.log");
        java.nio.file.Files.write(unrelated.toPath(), "trace".getBytes("UTF-8"));

        host.replyMode = "media";
        host.mediaMd5 = "mockmedia001";
        host.sent.clear();
        int before224 = host.sentImages.size();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "清理旧媒体测试", false));
        waitUntil(() -> host.sent.size() >= 1, 8000);
        boolean p32sent = waitUntil(() -> host.sentImages.size() > before224, 8000);
        Thread.sleep(600);
        check("P3-2 清理后仍能发送媒体", p32sent);
        int alive = 0;
        for (String n : oldNames) {
            if (new java.io.File(cdir, n).exists()) alive++;
        }
        check("P3-2 过期 wcai_send_* 已被清理", alive == 0);
        check("P3-2 不误删其它缓存文件", unrelated.exists());
        // 跨轮保留：刚发出的文件在「下一次发送触发清理」时必须仍在（保留窗口生效）
        if (p32sent) {
            String firstSent = host.sentImages.get(host.sentImages.size() - 1).text;
            host.mediaMd5 = "mockmedia002";
            host.sent.clear();
            int before2nd = host.sentImages.size();
            deliver(msg("wxid_friend", "wxid_friend", false, false, "第二次触发清理", false));
            waitUntil(() -> host.sentImages.size() > before2nd, 8000);
            Thread.sleep(600);
            check("P3-2 上一轮刚发的文件在下次清理时未被删除", new java.io.File(firstSent).exists());
            host.mediaMd5 = "mockmedia001";
        }
        host.replyMode = "reply";
        }



        // 14b. 大响应回归（审查「测试缺口 6①」）：v1.3.2 修过「逐字符读响应卡死 worker」，
        // 这里用 >1MB 且含 1.4M 字符 base64 的响应验证分块字节读仍然完成且不超时。
        if (!realMode) {
        host.replyMode = "media-large";
        host.sent.clear();
        int largeImagesBefore = host.sentImages.size();
        long largeStart = System.currentTimeMillis();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "重发超大媒体", false));
        boolean largeTextSent = waitUntil(() -> host.sent.size() >= 1, 20000);
        long largeElapsed = System.currentTimeMillis() - largeStart;
        check("大响应(>1MB)仍能读完并回复", largeTextSent);
        check("大响应处理未卡死 worker(<=15s)", largeElapsed <= 15000);
        // 1.4M 字符 b64 超过插件 900,000 字符上限 → 应跳过发送、不崩溃
        Thread.sleep(600);
        check("超大媒体超过 b64 上限时不调用 sendImage", host.sentImages.size() == largeImagesBefore);
        host.replyMode = "reply";
        // 大响应之后文本链路必须立刻恢复（worker 没被卡住）
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "大响应后文本回归", false));
        check("大响应后文本链路仍正常", waitUntil(() -> host.sent.size() >= 1, 8000));
        }

        // 14e. 解码后 >700KB 的媒体（审查「测试缺口 6③」，夹具 media-too-big=解码 700,001 字节）：
        // 与 14b 的 media-large（1.4M 字符纯占位串，触发 900,000 字符上限）是不同语义的载荷——
        // 本夹具是「解码后超过 700KB 字节上限」的真实形状大文件。因 700,001 字节的合法 b64 必为
        // 933,336 字符 > 900,000 上限，拒绝实际发生在 b64 长度门（见 MockHost 注释）；断言锁定
        // 用户可见结果：媒体不发送、文字照发、worker 不崩溃。
        if (!realMode) {
        host.replyMode = "media-too-big";
        host.sent.clear();
        int bigImagesBefore = host.sentImages.size();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "重发解码超限媒体", false));
        boolean bigTextSent = waitUntil(() -> host.sent.size() >= 1, 8000);
        Thread.sleep(800);
        check("解码超限媒体(>700KB)文字仍发送", bigTextSent);
        // 不调用 sendImage 且不崩溃：随后的文本回归能正常回复 = worker 存活
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "解码超限后文本回归", false));
        boolean bigWorkerAlive = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("解码超限媒体不调用 sendImage 且 worker 不崩溃",
            host.sentImages.size() == bigImagesBefore && bigWorkerAlive);
        host.replyMode = "reply";
        }

        // 11. 去重：同一条消息重复投递只处理一次
        host.sent.clear();
        MockMsg dup = msg("wxid_friend", "wxid_friend", false, false, "重复消息", false);
        deliver(dup);
        waitUntil(() -> host.sent.size() >= 1, 8000);
        int before = host.sent.size();
        deliver(dup);
        Thread.sleep(1500);
        check("重复消息去重", host.sent.size() == before);

        // 12. Phase A/B1：图片/表情包消息（msg_type 可选字段 + B1 图片字符串字段）
        // 历史里的图片消息应归一化为 [图片]，不能把微信原始 XML 喂给模型
        MockMsg histImage = new MockMsg(1100L, "wxid_friend", "wxid_friend", false, "<msg><img cdnbigimgurl=\"x\"/></msg>", System.currentTimeMillis() - 9000L);
        histImage.msgType = "image";
        host.history.add(histImage);

        // B1：真实本地 JPEG 夹具（模拟微信已解密的缩略图文件）
        Path fakeJpeg = Files.createTempFile(mockMmRoot.toPath(), "wcai-img-", ".jpg");
        Files.write(fakeJpeg, new byte[]{ (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
            0x00, 0x10, 0x4A, 0x46, 0x49, 0x46, 0x00, 0x01, 0x01, 0x00,
            0x00, 0x01, 0x00, 0x01, 0x00, 0x00, (byte) 0xFF, (byte) 0xD9 });
        String fakeJpegPath = fakeJpeg.toAbsolutePath().toString();

        host.sent.clear();
        host.lastEventBody = "";
        deliver(mediaMsg("wxid_friend", "wxid_friend", false, false, "image", false));
        boolean imageReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("图片消息触发自动回复", imageReplied);
        if (imageReplied) {
            check("图片回复发往正确会话", "wxid_friend".equals(host.sent.get(0).talker));
            check("B1 插件不调用 WA downloadImg", host.downloadImgCalls == 0);
            check("B1 图片消息不打印探针到 plugin.log", host.logs.stream().noneMatch(l -> l.contains("[IMG-PROBE]")));
            if (!realMode) {
                JSONObject ev = new JSONObject(host.lastEventBody);
                JSONObject mm = ev.getJSONObject("message");
                check("图片事件 msg_type=image", "image".equals(mm.optString("msg_type")));
                check("图片事件文本占位为[图片]", "[图片]".equals(mm.optString("text")));
                check("图片事件不带 media_path（插件不下载）", mm.optString("media_path", "").length() == 0);
                check("图片事件上报 image_md5", "mock_md5_001".equals(mm.optString("image_md5")));
                check("图片事件上报 image_url（big 优先）", "https://example.invalid/big.jpg".equals(mm.optString("image_url")));
                check("图片事件上报 image_key", "mock_img_key".equals(mm.optString("image_key")));
                boolean histHasImage = false;
                JSONArray hist = ev.optJSONArray("history");
                if (hist != null) {
                    for (int i = 0; i < hist.length(); i++) {
                        JSONObject h = hist.optJSONObject(i);
                        if (h != null && "[图片]".equals(h.optString("text"))) histHasImage = true;
                    }
                }
                check("历史消息中的图片归一化为[图片]", histHasImage);
            }
        }

        // bigImgUrl 为空时用 midImgUrl 兜底
        host.sent.clear();
        MockMsg midOnly = mediaMsg("wxid_friend", "wxid_friend", false, false, "image", false);
        midOnly.bigImgUrl = "";
        deliver(midOnly);
        boolean midOnlyReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("bigImgUrl 为空时图片仍触发回复", midOnlyReplied);
        if (midOnlyReplied && !realMode) {
            JSONObject mm = new JSONObject(host.lastEventBody).getJSONObject("message");
            check("图片事件 image_url 用 midImgUrl 兜底", "https://example.invalid/mid.jpg".equals(mm.optString("image_url")));
        }

        // B1 本地缩略图通道：imgPath 指向真实 JPEG → 事件上报 image_b64/image_mime
        host.sent.clear();
        MockMsg thumbMsg = mediaMsg("wxid_friend", "wxid_friend", false, false, "image", false);
        thumbMsg.imgPath = fakeJpegPath;
        deliver(thumbMsg);
        boolean thumbReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("本地缩略图存在时图片仍触发回复", thumbReplied);
        if (thumbReplied && !realMode) {
            JSONObject mm = new JSONObject(host.lastEventBody).getJSONObject("message");
            String b64 = mm.optString("image_b64", "");
            check("图片事件上报 image_b64", b64.length() > 0);
            check("图片事件上报 image_mime=image/jpeg", "image/jpeg".equals(mm.optString("image_mime")));
            boolean magicOk = false;
            try {
                byte[] d = java.util.Base64.getDecoder().decode(b64);
                magicOk = d.length > 3 && (d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8 && (d[2] & 0xFF) == 0xFF;
            } catch (Throwable t) {}
            check("image_b64 解码后是 JPEG", magicOk);
            check("本地缩略图通道未调用 downloadImg", host.downloadImgCalls == 0);
        }

        // THUMBNAIL_DIRPATH:// 虚拟路径无法解析时优雅降级（无 b64、仍回复）
        host.sent.clear();
        MockMsg virtualMsg = mediaMsg("wxid_friend", "wxid_friend", false, false, "image", false);
        virtualMsg.imgPath = "THUMBNAIL_DIRPATH://th_0123456789abcdef0123456789abcdef";
        deliver(virtualMsg);
        boolean virtualReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("虚拟路径无法解析时图片仍触发回复", virtualReplied);
        if (virtualReplied && !realMode) {
            JSONObject mm = new JSONObject(host.lastEventBody).getJSONObject("message");
            check("虚拟路径无法解析时不上报 image_b64", mm.optString("image_b64", "").length() == 0);
        }

        // ===== 多用户（应用分身）支持：MicroMsg 根目录动态解析（插件 1.4.2） =====
        // 回归护栏：根目录下存在 voice2 子目录（真机结构）时，图片解析不得因未定义变量抛
        // EvaluationError（BeanShell 不捕获）而整条消息不回复——该 bug 只在真机路径暴露。
        java.io.File mmAcct = new java.io.File(mockMmRoot, "0123456789abcdef0123456789abcdef");
        new java.io.File(mmAcct, "voice2/ab/cd").mkdirs();
        java.io.File mmThumbDir = new java.io.File(mmAcct, "image2/ef/01");
        mmThumbDir.mkdirs();
        java.io.File mmThumb = new java.io.File(mmThumbDir, "th_ef0123456789abcdef0123456789abcd");
        byte[] cloneThumb = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x01, 0x22 };
        byte[] mainThumb = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x02, 0x33 };
        Files.write(mmThumb.toPath(), cloneThumb);
        Path mainThumbPath = mainMmRoot.resolve(mockMmRoot.toPath().relativize(mmThumb.toPath()));
        Files.createDirectories(mainThumbPath.getParent());
        Files.write(mainThumbPath, mainThumb);
        System.setProperty("wcai.mock.micromsg.dir", mainMmRoot.toString());

        String thumbnail = "THUMBNAIL_DIRPATH://th_ef0123456789abcdef0123456789abcd";
        check("分身 Context 优先于 mock 根目录", mockMmRoot.getCanonicalPath().equals(interp.eval("wcaiMicroMsgRoot();")));
        check("缩略图解析只返回分身文件", mmThumb.getCanonicalPath().equals(
            interp.eval("wcaiResolveImageFileOnce(\"" + thumbnail + "\");")));
        check("跨用户绝对图片路径拒绝", "".equals(
            interp.eval("wcaiResolveImageFileOnce(" + JSONObject.quote(mainThumbPath.toString()) + ");")));

        String originalMd5 = "fa013456789abcdef0123456789abcde";
        Path original = mmAcct.toPath().resolve("image2/fa/01/" + originalMd5 + ".jpg");
        Files.createDirectories(original.getParent());
        byte[] originalBytes = { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0x03, 0x44 };
        Files.write(original, originalBytes);
        check("原图 MD5 兜底命中精确文件", original.toFile().getCanonicalPath().equals(
            interp.eval("wcaiResolveOriginalByMd5(\"" + originalMd5 + "\");")));
        check("非法 MD5 和缩略图片段被拒绝", "".equals(interp.eval("wcaiResolveOriginalByMd5(\"../bad\");"))
            && "".equals(interp.eval("wcaiResolveImageFileOnce(\"THUMBNAIL_DIRPATH://th_../bad\");")));

        host.sent.clear();
        MockMsg mmMsg = mediaMsg("wxid_friend", "wxid_friend", false, false, "image", false);
        mmMsg.imgPath = thumbnail;
        deliver(mmMsg);
        boolean mmReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("MicroMsg 根目录含 voice2 时图片仍触发回复（未定义变量回归护栏）", mmReplied);
        if (mmReplied && !realMode) {
            JSONObject mm = new JSONObject(host.lastEventBody).getJSONObject("message");
            check("事件上报分身缩略图准确字节", Arrays.equals(cloneThumb,
                Base64.getDecoder().decode(mm.optString("image_b64", ""))));
        }


        // getImageMsg() 返回 null 时优雅降级：仍回复、不带图片字段、不崩溃
        host.sent.clear();
        MockMsg nullImg = mediaMsg("wxid_friend", "wxid_friend", false, false, "image", false);
        nullImg.imageMsgNull = true;
        deliver(nullImg);
        boolean nullImgReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("ImageMsg 为 null 时仍触发回复", nullImgReplied);
        if (nullImgReplied && !realMode) {
            JSONObject mm = new JSONObject(host.lastEventBody).getJSONObject("message");
            check("ImageMsg 为 null 时不上报图片字段",
                mm.optString("image_md5", "").length() == 0
                    && mm.optString("image_url", "").length() == 0
                    && mm.optString("image_key", "").length() == 0);
        }

        // 表情包：WA 无读取表情内容接口，只打标占位（B1 不上报图片字段）
        host.sent.clear();
        deliver(mediaMsg("wxid_friend", "wxid_friend", false, false, "emoji", false));
        boolean emojiReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("表情包消息触发自动回复", emojiReplied);
        if (emojiReplied && !realMode) {
            JSONObject mm = new JSONObject(host.lastEventBody).getJSONObject("message");
            check("表情包事件 msg_type=emoji", "emoji".equals(mm.optString("msg_type")));
            check("表情包事件文本占位为[表情包]", "[表情包]".equals(mm.optString("text")));
            check("表情包事件不带 media_path", mm.optString("media_path", "").length() == 0);
            check("表情包事件不带图片字段",
                mm.optString("image_md5", "").length() == 0
                    && mm.optString("image_url", "").length() == 0
                    && mm.optString("image_key", "").length() == 0);
        }

        // Phase C1：表情包 XML 含 md5/cdnurl → 事件上报清洗后的 image_url + image_md5（不下载）
        host.sent.clear();
        String emojiXml = "<msg><emoji md5=\"0123456789abcdef0123456789abcdef\" cdnurl = \"http*#*//vweixinf.tc.qq.com/110/20401/stodownload?m=x&amp;filekey=abc\" /></msg>";
        MockMsg emojiXmlMsg = new MockMsg(++msgIdSeq, "wxid_friend", "wxid_friend", false, emojiXml, System.currentTimeMillis());
        emojiXmlMsg.msgType = "emoji";
        deliver(emojiXmlMsg);
        boolean emojiXmlReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("表情包 XML 消息仍触发回复", emojiXmlReplied);
        if (emojiXmlReplied && !realMode) {
            JSONObject mm = new JSONObject(host.lastEventBody).getJSONObject("message");
            check("表情包 XML 上报 image_md5", "0123456789abcdef0123456789abcdef".equals(mm.optString("image_md5")));
            String emojiUrl = mm.optString("image_url", "");
            check("表情包 XML 上报清洗后的 cdnurl",
                emojiUrl.startsWith("http://vweixinf.tc.qq.com/")
                    && emojiUrl.contains("&filekey=abc")
                    && !emojiUrl.contains("*#*")
                    && !emojiUrl.contains("&amp;"));
            check("表情包 XML 事件仍不带 media_path", mm.optString("media_path", "").length() == 0);
            check("表情包 XML 不调用 downloadImg", host.downloadImgCalls == 0);
        }


        // 精确命中文件与另一账号的更新语音同时存在。
        String bufid = "abcdef1234567890abcdef1234567890";
        String relativeVoicePath = voiceFixturePath(bufid);
        Path exact = mmAcct.toPath().resolve(relativeVoicePath);
        Files.createDirectories(exact.getParent());
        byte[] silkBytes = new byte[64];
        silkBytes[0] = 0x02;
        silkBytes[1] = 0x23;
        Files.write(exact, silkBytes);
        Files.setLastModifiedTime(exact, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 30_000L));
        Path otherAccount = mockMmRoot.toPath().resolve("fedcba9876543210fedcba9876543210");
        Path newer = otherAccount.resolve("voice2/ab/cd/msg_other.amr");
        Files.createDirectories(newer.getParent());
        byte[] otherBytes = { 0x02, 0x55 };
        Files.write(newer, otherBytes);
        Path otherUserVoice = mainMmRoot.resolve(mockMmRoot.toPath().relativize(exact));
        Files.createDirectories(otherUserVoice.getParent());
        Files.write(otherUserVoice, otherBytes);
        String otherBufid = "0123456789abcdef0123456789abcdef";
        Path exactB = mmAcct.toPath().resolve(voiceFixturePath(otherBufid));
        Files.createDirectories(exactB.getParent());
        Files.write(exactB, otherBytes);
        String hostIdA = "msg_" + bufid + ".amr";
        String hostIdB = "msg_" + otherBufid;
        String resolveHostVoice = "wcaiResolveVoiceFile(\"" + bufid + "\", \"" + hostIdA + "\");";
        check("当前账号无法确认时不定位语音", "".equals(interp.eval(resolveHostVoice)));
        interp.set("testVoiceAccount", null);
        interp.eval("java.io.File wcaiVoiceAccountRoot(java.io.File root) { return testVoiceAccount; }");
        interp.set("testVoiceAccount", otherAccount.toFile().getCanonicalFile());
        check("即使文件唯一，也拒绝其它账号的语音", "".equals(interp.eval(resolveHostVoice)));
        interp.set("testVoiceAccount", mmAcct.getCanonicalFile());
        check("语音精确路径归属分身 Context", exact.toFile().getCanonicalPath().equals(
            interp.eval(resolveHostVoice)));
        check("定位器拒绝空宿主标识和有效 XML bufid", "".equals(interp.eval(
            "wcaiResolveVoiceFile(\"" + bufid + "\", \"\");")));
        int callsBeforeVoice = host.silkToMp3Calls;
        int logsBeforeVoice = host.logs.size();

        host.sent.clear();
        String voiceXml = "<msg><voicemsg endflag=\"1\" length=\"1024\" voicelength=\"3200\" bufid=\"" + bufid + "\" fromusername=\"wxid_friend\" /></msg>";
        MockMsg voiceMsg = new MockMsg(++msgIdSeq, "wxid_friend", "wxid_friend", false, voiceXml, System.currentTimeMillis());
        voiceMsg.msgType = "voice";
        voiceMsg.imgPath = hostIdA;
        deliver(voiceMsg);
        boolean voiceReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("语音消息触发回复", voiceReplied);
        if (voiceReplied && !realMode) {
            JSONObject vm = new JSONObject(host.lastEventBody).getJSONObject("message");
            check("语音事件 msg_type=voice", "voice".equals(vm.optString("msg_type")));
            check("语音事件占位文本", "[语音]".equals(vm.optString("text")));
            check("语音事件带 voice_ms", vm.optLong("voice_ms", 0L) == 3200L);
            String vB64 = vm.optString("voice_b64", "");
            check("语音事件带 voice_b64（转码上报）", vB64.length() > 0);
            if (vB64.length() > 0) {
                byte[] decoded = java.util.Base64.getDecoder().decode(vB64);
                check("voice_b64 解码后以 MP3 帧头开头", decoded.length >= 2 && (decoded[0] & 0xFF) == 0xFF && (decoded[1] & 0xFF) == 0xF3);
                check("voice_b64 包含精确 bufid 文件的字节", decoded.length >= 2
                    && Arrays.equals(silkBytes, Arrays.copyOfRange(decoded, 2, decoded.length)));
            }
            check("语音转码调用 silkToMp3 mock", host.silkToMp3Calls == callsBeforeVoice + 1);
            check("语音不调用 downloadImg", host.downloadImgCalls == 0);
            check("语音事件不带 media_path", vm.optString("media_path", "").length() == 0);
        }

        host.sent.clear();
        MockMsg hostVoice = new MockMsg(++msgIdSeq, "wxid_friend2", "wxid_friend2", false, "1024", System.currentTimeMillis());
        hostVoice.msgType = "voice";
        hostVoice.imgPath = hostIdB;
        deliver(hostVoice);
        boolean hostVoiceReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("真机语音格式无 XML 仍触发回复", hostVoiceReplied);
        if (hostVoiceReplied && !realMode) {
            JSONObject vm = new JSONObject(host.lastEventBody).getJSONObject("message");
            byte[] decoded = java.util.Base64.getDecoder().decode(vm.optString("voice_b64", ""));
            check("第二会话语音 getImgPath 精确命中原消息文件", decoded.length >= 2
                && Arrays.equals(otherBytes, Arrays.copyOfRange(decoded, 2, decoded.length)));
        }
        check("宿主标识与 XML bufid 冲突时拒绝语音", "".equals(interp.eval(
            "wcaiResolveVoiceFile(\"" + bufid + "\", \"msg_other_voice\");")));
        check("越界宿主标识拒绝语音", "".equals(interp.eval(
            "wcaiResolveVoiceFile(\"\", \"../msg_" + bufid + "\");")));
        check("入队账号与当前登录账号不一致时拒绝读取语音", Boolean.FALSE.equals(
            interp.eval("wcaiSameVoiceAccount(\"wxid_previous\");")));

        host.sent.clear();
        String loginBeforeConversion = host.loginWxid;
        int eventsBeforeVoiceSwitch = host.eventCount;
        host.loginWxidAfterVoiceConversion = "wxid_other_account";
        MockMsg switchedVoice = new MockMsg(++msgIdSeq, "wxid_voice_sw", "wxid_voice_sw", false, "1024", System.currentTimeMillis());
        switchedVoice.msgType = "voice";
        switchedVoice.imgPath = hostIdA;
        try {
            deliver(switchedVoice);
            Thread.sleep(1000);
            check("转码期间账号切换后丢弃该账号任务（0事件0回复）",
                host.eventCount == eventsBeforeVoiceSwitch && sentTo("wxid_voice_sw") == 0);
        } finally {
            host.loginWxidAfterVoiceConversion = null;
            host.loginWxid = loginBeforeConversion;
            // 重置账号追踪状态避免影响后续断言
            interp.eval("wcaiCurrentLoginGen(\"" + loginBeforeConversion + "\");");
        }

        // 同账号双会话交错，宿主标识缺失或与 XML 冲突时保留占位。
        // 文件缺失、无任何标识和账号间路径重复也都回落。
        Path ambiguous = otherAccount.resolve(relativeVoicePath);
        String[] missContents = {
            voiceXml,
            "<msg><voicemsg voicelength=\"2400\" bufid=\"" + otherBufid + "\" /></msg>",
            "<msg><voicemsg voicelength=\"1600\" bufid=\"ffffffffffffffffffffffffffffffff\" /></msg>",
            "1024",
            voiceXml
        };
        String[] missHostIds = { "", hostIdA, "msg_ffffffffffffffffffffffffffffffff", "", hostIdA };
        String[] cases = { "第二会话 XML 引用第一会话文件且缺宿主标识", "第一会话宿主标识与第二会话 bufid 冲突",
            "精确文件缺失", "无语音 XML 和宿主标识", "账号间 bufid 重复" };
        long[] durations = { 3200L, 2400L, 1600L, 0L, 3200L };
        for (int i = 0; i < missContents.length; i++) {
            if (i == missContents.length - 1) {
                Files.createDirectories(ambiguous.getParent());
                Files.write(ambiguous, otherBytes);
            }
            int callsBeforeMiss = host.silkToMp3Calls;
            host.sent.clear();
            String talker = i == 0 ? "wxid_friend2" : "wxid_friend";
            MockMsg miss = new MockMsg(++msgIdSeq, talker, talker, false, missContents[i], System.currentTimeMillis());
            miss.msgType = "voice";
            miss.imgPath = missHostIds[i];
            deliver(miss);
            boolean repliedToMiss = waitUntil(() -> sentTo(talker) == 1, 8000);
            check(cases[i] + "仍触发回复", repliedToMiss);
            if (repliedToMiss && !realMode) {
                JSONObject vm = new JSONObject(host.lastEventBody).getJSONObject("message");
                check(cases[i] + "不带 voice_b64", !vm.has("voice_b64"));
                check(cases[i] + "保留语音占位", "[语音]".equals(vm.optString("text")));
                check(cases[i] + "保留时长", vm.optLong("voice_ms", 0L) == durations[i]);
                check(cases[i] + "保留消息类型", "voice".equals(vm.optString("msg_type")));
                check(cases[i] + "不调用转码", host.silkToMp3Calls == callsBeforeMiss);
            }
        }
        check("语音精确定位及回落均无 BeanShell 求值异常", host.logs.subList(logsBeforeVoice, host.logs.size())
            .stream().noneMatch(l -> l.contains("EvaluationError") || l.contains("worker 异常")));
        if (!realMode) {
            String singleQuoted = "<msg><voicemsg bufid='" + bufid + "' voicelength='3200'/></msg>";
            interp.set("testXml", singleQuoted);
            check("零消息 ID 和未知时间不会合并成同一个事件",
                !interp.eval("wcaiEventId(0L, 0L);").equals(interp.eval("wcaiEventId(0L, 0L);")));
            check("XML 属性支持单引号", Boolean.TRUE.equals(interp.eval(
                "wcaiMediaElement(testXml, \"voicemsg\").getAttribute(\"voicelength\").equals(\"3200\");")));
            interp.set("testXml", "<msg><other bufid='" + bufid + "'/><voicemsg description=\"bufid='other'\"/></msg>");
            check("XML 不会读取其它标签或引号内伪属性", "".equals(interp.eval(
                "wcaiMediaElement(testXml, \"voicemsg\").getAttribute(\"bufid\");")));

            interp.set("testVoicePath", exact.toString());
            host.voiceOutputBytes = 1_200_000;
            String exactB64 = (String) interp.eval("wcaiConvertVoiceToMp3Base64(testVoicePath);");
            check("语音 1,200,000 字节可上报", Base64.getDecoder().decode(exactB64).length == 1_200_000);
            host.voiceOutputBytes++;
            check("语音超过 1,200,000 字节回落", "".equals(
                interp.eval("wcaiConvertVoiceToMp3Base64(testVoicePath);")));
            host.failVoiceAfterWrite = true;
            check("转码产物写入后返回失败仍回落", "".equals(
                interp.eval("wcaiConvertVoiceToMp3Base64(testVoicePath);")));
            host.failVoiceAfterWrite = false;
            Files.delete(ambiguous);
            int beforeOversizeVoice = host.silkToMp3Calls;
            host.sent.clear();
            MockMsg oversizedMsg = mediaMsg("wxid_voice_limit", "wxid_voice_limit", false, false, "voice", false);
            oversizedMsg.imgPath = hostIdA;
            deliver(oversizedMsg);
            check("转码附件超限时，实际 POST 仍带有语音占位",
                waitUntil(() -> sentTo("wxid_voice_limit") == 1, 8000)
                    && host.silkToMp3Calls == beforeOversizeVoice + 1
                    && "[语音]".equals(new JSONObject(host.lastEventBody).getJSONObject("message").optString("text"))
                    && !new JSONObject(host.lastEventBody).getJSONObject("message").has("voice_b64"));
            host.voiceOutputBytes = 0;
            try (var files = Files.list(Paths.get(cacheDir))) {
                check("转码成功、超限、失败均清理临时文件", files.noneMatch(f -> f.getFileName().toString().startsWith("wcai_voice_")));
            }

            JSONObject oversizedVoice = new JSONObject().put("text", "[语音]").put("voice_b64", "A".repeat(1_600_000));
            JSONObject oversized = new JSONObject().put("message", oversizedVoice)
                .put("history", new JSONArray().put("汉".repeat(200_000)));
            interp.set("testEnvelope", oversized);
            String safe = (String) interp.eval("wcaiBoundEvent(testEnvelope, testEnvelope.getJSONObject(\"message\"));");
            JSONObject reduced = new JSONObject(safe);
            check("语音事件总长按 UTF-8 控制且保留占位和历史",
                safe.getBytes(StandardCharsets.UTF_8).length <= 2 * 1024 * 1024
                && !reduced.getJSONObject("message").has("voice_b64")
                && "[语音]".equals(reduced.getJSONObject("message").optString("text"))
                && reduced.getJSONArray("history").length() == 1);
        }
        System.clearProperty("wcai.mock.micromsg.dir");

        // 群聊图片：未 @ 不触发，@ 才触发
        host.sent.clear();
        deliver(mediaMsg("123@chatroom", "wxid_friend", false, true, "image", false));
        Thread.sleep(1500);
        check("群图片未@我时不回复", host.sent.isEmpty());
        host.sent.clear();
        deliver(mediaMsg("123@chatroom", "wxid_friend", false, true, "image", true));
        boolean groupImageReplied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("群图片@我时触发回复", groupImageReplied);

        // 图片消息同样走 msgId 去重
        host.sent.clear();
        MockMsg dupImage = mediaMsg("wxid_friend", "wxid_friend", false, false, "image", false);
        deliver(dupImage);
        waitUntil(() -> host.sent.size() >= 1, 8000);
        int imageSentBefore = host.sent.size();
        deliver(dupImage);
        Thread.sleep(1200);
        check("图片消息重复投递去重", host.sent.size() == imageSentBefore);

        // 自己发出的图片不触发 /ai 命令，也不回复
        host.sent.clear();
        deliver(mediaMsg("wxid_friend", "wxid_self", true, false, "image", false));
        Thread.sleep(1000);
        check("自己发送的图片不触发回复", host.sent.isEmpty());

        // 媒体用例之后文本链路仍正常（回归）
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "文本回归验证", false));
        check("媒体用例后文本链路仍正常回复", waitUntil(() -> host.sent.size() >= 1, 8000));

        if (!realMode) {
            checkQuietHoursDuringReplies();
            checkSlowResponseDeadline(port);
            checkStalledRequestDeadline(port);
            checkLinkCards();
            host.sent.clear();
            int beforeQueue = host.eventCount;
            CountDownLatch releaseQueue = new CountDownLatch(1);
            host.releaseEvent = releaseQueue;
            try {
                deliver(msg("wxid_friend", "wxid_friend", false, false, "队列测试首条", false));
                check("队列测试首条进入桥接", waitUntil(() -> host.eventCount == beforeQueue + 1, 5000));
                interp.eval("for (int i=0; i<64; i++) { JSONObject q = new JSONObject(); q.put(\"kind\", \"event\"); "
                    + "q.put(\"talker\", \"wxid_friend\"); q.put(\"reply_state\", wcaiReplyState.get()); q.put(\"queued_at\", System.nanoTime()-61000000000L); wcaiQueue.offer(q); }");
                deliver(msg("wxid_overflow", "wxid_overflow", false, false, "满队列丢弃此事件", false));
                check("事件入口保持 64 条上限", Integer.valueOf(64).equals(interp.eval("wcaiQueue.size();")));
            } finally {
                host.releaseEvent = null;
                releaseQueue.countDown();
            }
            check("过期事件消费时丢弃", waitUntil(() -> {
                try { return Boolean.TRUE.equals(interp.eval("wcaiQueue.isEmpty();")); }
                catch (Exception ignored) { return false; }
            }, 5000));
            deliver(msg("wxid_queue_next", "wxid_queue_next", false, false, "队列清空后的标记", false));
            check("溢出及过期任务均未发往桥接",
                waitUntil(() -> sentTo("wxid_queue_next") == 1, 8000)
                    && host.eventCount == beforeQueue + 2 && sentTo("wxid_overflow") == 0);

            int beforeDisable = host.eventCount;
            CountDownLatch releaseDisabled = new CountDownLatch(1);
            host.releaseEvent = releaseDisabled;
            host.sent.clear();
            try {
                deliver(msg("wxid_disable", "wxid_disable", false, false, "停用前在途消息", false));
                check("停用测试首条进入桥接", waitUntil(() -> host.eventCount == beforeDisable + 1, 5000));
                deliver(msg("wxid_disable", "wxid_disable", false, false, "停用前排队消息", false));
                deliver(msg("wxid_control", "wxid_self", true, false, "/ai off", false));
            } finally {
                host.releaseEvent = null;
                releaseDisabled.countDown();
            }
            check("停用后在途回复与已排队事件均丢弃", waitUntil(() -> {
                try { return Boolean.TRUE.equals(interp.eval("wcaiQueue.isEmpty();")); }
                catch (Exception ignored) { return false; }
            }, 5000) && host.eventCount == beforeDisable + 1 && sentTo("wxid_disable") == 0);
            deliver(msg("wxid_control", "wxid_self", true, false, "/ai on", false));

            int beforeRestart = host.eventCount;
            CountDownLatch releaseRestart = new CountDownLatch(1);
            host.releaseEvent = releaseRestart;
            try {
                deliver(msg("wxid_old", "wxid_old", false, false, "重新启用前的在途消息", false));
                check("快速停用测试首条进入桥接", waitUntil(() -> host.eventCount == beforeRestart + 1, 5000));
                deliver(msg("wxid_old", "wxid_old", false, false, "重新启用前的排队消息", false));
                deliver(msg("wxid_control", "wxid_self", true, false, "/ai off", false));
                deliver(msg("wxid_control", "wxid_self", true, false, "/ai on", false));
                deliver(msg("wxid_fresh", "wxid_fresh", false, false, "重新启用后的消息", false));
            } finally {
                host.releaseEvent = null;
                releaseRestart.countDown();
            }
            check("重新启用只回复新事件", waitUntil(() -> sentTo("wxid_fresh") == 1, 8000)
                && host.eventCount == beforeRestart + 2 && sentTo("wxid_old") == 0);

            CountDownLatch releaseFirstPart = new CountDownLatch(1);
            host.replyMode = "media";
            host.afterSendText = talker -> {
                if ("wxid_disable_media".equals(talker)) {
                    try { releaseFirstPart.await(5, TimeUnit.SECONDS); }
                    catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                }
            };
            try {
                deliver(msg("wxid_disable_media", "wxid_disable_media", false, false, "带媒体回复", false));
                check("停用前回复正文已交给宿主", waitUntil(() -> sentTo("wxid_disable_media") == 1, 5000));
                deliver(msg("wxid_control", "wxid_self", true, false, "/ai off", false));
                deliver(msg("wxid_control", "wxid_self", true, false, "/ai on", false));
            } finally {
                host.afterSendText = null;
                host.replyMode = "reply";
                releaseFirstPart.countDown();
            }
            deliver(msg("wxid_media_next", "wxid_media_next", false, false, "媒体回复后的标记", false));
            check("停用作废上一条回复尚未发送的媒体", waitUntil(() -> sentTo("wxid_media_next") == 1, 8000)
                && host.sentImages.stream().noneMatch(sent -> "wxid_disable_media".equals(sent.talker)));

            int closedPort;
            try (java.net.ServerSocket closed = new java.net.ServerSocket(0)) {
                closedPort = closed.getLocalPort();
            }
            CountDownLatch releaseWake = new CountDownLatch(1);
            context.releaseWake = releaseWake;
            try {
                interp.set("wcaiBridgePort", closedPort);
                Object first = interp.eval("wcaiEnsureAppAwake();");
                Object second = interp.eval("wcaiEnsureAppAwake();");
                check("慢唤醒不叠加广播线程", Boolean.FALSE.equals(first) && Boolean.FALSE.equals(second)
                    && context.wakeCalls.get() == 1);
            } finally {
                interp.set("wcaiBridgePort", port);
                releaseWake.countDown();
                context.releaseWake = null;
            }
            checkReviewRegressions(port);
        }

        // 13. 卸载清理
        interp.eval("onUnload();", interp.getNameSpace());
        check("onUnload 不抛异常且记录日志", host.logs.stream().anyMatch(l -> l.contains("已卸载")));

        if (!realMode) host.stopServer();
        System.out.println("\n===== 插件仿真测试结果 =====");
        System.out.println("通过: " + passed + "，失败: " + failures.size());
        for (String f : failures) System.out.println("  ✗ " + f);
        if (!failures.isEmpty()) return 1;
        System.out.println("全部通过 ✓");
        return 0;
    }

    static long sentTo(String talker) {
        synchronized (host.sent) {
            return host.sent.stream().filter(sent -> talker.equals(sent.talker)).count();
        }
    }

    private static void seedContactDirectory() {
        for (int i = 0; i < 201; i++) {
            host.friends.add(new MockFriend("directory_" + i, "目录昵称" + i, "目录备注" + i));
        }
        host.friends.set(host.friends.size() - 1, new MockFriend("directory_200", "目录回退名") {
            @Override public String getNickname() { return ""; }
        });
        host.friends.add(new MockFriend("broken_friend", "") {
            @Override public String getNickname() { throw new IllegalStateException("getter privacy marker"); }
        });
        for (String id : List.of("", "fake@chatroom", "filehelper", "weixin", "gh_fixture", "newsapp")) {
            host.friends.add(new MockFriend(id, "excluded"));
        }
        host.friends.add(new MockFriend(host.loginWxid, "excluded"));
        host.friends.add(new MockFriend("nameless_friend", "") {
            @Override public String getRemark() { return null; }
        });
    }

    private static void checkContactSync(List<MockFriend> defaultFriends) throws Exception {
        final long day = 86_400_000L;
        final String syncedKey = "wcai_contacts_synced_at";
        final String enabledKey = "wcai_contacts_sync_enabled";
        final String owner = host.loginWxid;
        boolean synced = waitUntil(() -> host.config.containsKey(syncedKey), 8000);
        check("首次 worker 心跳同步并写入本地时间", synced);
        List<JSONObject> posts = List.copyOf(host.contactsPosts);
        check("204 个好友只发送两个通讯录批次", posts.size() == 2);
        List<JSONObject> rows = new ArrayList<>();
        for (JSONObject post : posts) {
            JSONArray contacts = post.getJSONArray("contacts");
            for (int i = 0; i < contacts.length(); i++) rows.add(contacts.getJSONObject(i));
        }
        check("通讯录 v1 请求含账号、版本及完整快照分批元数据", posts.size() == 2
                && posts.stream().allMatch(p -> p.getInt("protocol") == 1 && p.getBoolean("complete")
                    && owner.equals(p.getString("login_wxid")) && "1.4.12".equals(p.getString("plugin_version"))
                    && p.getInt("total") == 204)
                && posts.get(0).getInt("offset") == 0 && posts.get(0).getJSONArray("contacts").length() == 200
                && posts.get(1).getInt("offset") == 200 && posts.get(1).getJSONArray("contacts").length() == 4);
        check("首批携带心跳代次，后续批携带首批返回的 64 位代次", posts.size() == 2
                && posts.get(0).getLong("sync_generation") == 3_000_000_000L
                && posts.get(1).optLong("sync_generation", -1) == host.contactsGeneration);
        check("单个好友 getter 抛异常时跳过并继续", rows.stream().noneMatch(r -> r.getString("wxid").equals("broken_friend"))
                && rows.stream().anyMatch(r -> r.getString("wxid").equals("nameless_friend")));
        check("空 ID、群聊、系统账号和公众号均过滤", rows.stream().noneMatch(r ->
                Set.of("", "fake@chatroom", "filehelper", "weixin", "gh_fixture", "newsapp").contains(r.getString("wxid"))));
        check("通讯录跳过当前登录账号本人", rows.stream().noneMatch(r -> owner.equals(r.getString("wxid"))));
        check("通讯录读取昵称和备注，保留显示名回退和空串", rows.stream().anyMatch(r ->
                "directory_0".equals(r.getString("wxid")) && "目录昵称0".equals(r.getString("nickname"))
                    && "目录备注0".equals(r.getString("remark")))
                && rows.stream().anyMatch(r -> "directory_200".equals(r.getString("wxid"))
                    && "目录回退名".equals(r.getString("nickname")) && r.getString("remark").isEmpty())
                && rows.stream().anyMatch(r -> "nameless_friend".equals(r.getString("wxid"))
                    && r.getString("nickname").isEmpty() && r.getString("remark").isEmpty()));
        check("通讯录日志仅含计数、耗时及分类", host.logs.stream().noneMatch(l ->
                l.contains("目录昵称") || l.contains("目录备注") || l.contains("getter privacy marker"))
                && waitUntil(() -> host.logs.stream().anyMatch(l -> l.startsWith("联系人同步: n=204 batches=2 ok=2 cost=")), 1000));
        check("App 下发的同名字段不覆盖通讯录本地配置", "true".equals(host.config.get(enabledKey))
                && synced && !String.valueOf(Long.MAX_VALUE).equals(host.config.get(syncedKey)));

        long last = host.getLong(syncedKey, 1);
        long due = last + day;
        syncContactsAt(due - 1);
        check("不足 24 小时不上传", host.contactsPosts.size() == 2);
        try {
            int reads = host.friendListReads;
            interp.eval("wcaiSetRepliesEnabled(false);");
            syncContactsAt(due);
            check("停用时不读取或上传好友", host.friendListReads == reads && host.contactsPosts.size() == 2);
            interp.eval("wcaiSetRepliesEnabled(true);");
            host.loginWxid = "";
            syncContactsAt(due);
            check("登出时不读取或上传好友", host.friendListReads == reads && host.contactsPosts.size() == 2);
            host.loginWxid = owner;
            interp.eval("wcaiContactsSyncEnabled = false;");
            syncContactsAt(due);
            check("通讯录本地开关关闭时跳过读取", host.friendListReads == reads && host.contactsPosts.size() == 2);
            interp.eval("wcaiContactsSyncEnabled = true;");

            host.loginWxidAfterFriendList = "changed_while_reading";
            syncContactsAt(due);
            check("读取好友期间切换账号时整次丢弃", host.contactsPosts.size() == 2
                    && host.getLong(syncedKey, 0) == last);
            host.loginWxidAfterFriendList = null;
            host.loginWxid = owner;

            host.loginWxidAfterContactsPost = "changed_during_post";
            syncContactsAt(due);
            check("首批在途时切换账号则停止后续批次且不记成功", host.contactsPosts.size() == 3
                    && host.getLong(syncedKey, 0) == last);
            host.loginWxidAfterContactsPost = null;
            host.loginWxid = owner;

            host.contactsStatus = 404;
            syncContactsAt(due);
            check("旧 App 返回 404 时只尝试首批且不记成功", host.contactsPosts.size() == 4
                    && host.getLong(syncedKey, 0) == last
                    && host.logs.stream().anyMatch(l -> l.equals("WARN 联系人同步失败: HTTP 404")));
            int readsAfter404 = host.friendListReads;
            int logsAfter404 = host.logs.size();
            syncContactsAt(due + 3_600_000L - 1);
            check("404 后一小时内跳过读取、上传和日志", host.contactsPosts.size() == 4
                    && host.friendListReads == readsAfter404 && host.logs.size() == logsAfter404
                    && contactWarnings("HTTP 404") == 1);
            host.sent.clear();
            deliver(msg("wxid_friend", "wxid_friend", false, false, "旧 App 仍回复消息", false));
            check("通讯录 404 后消息链路照常工作", waitUntil(() -> !host.sent.isEmpty(), 8000));
            host.contactsStatus = 200;

            host.friends.clear();
            long retry = due + 3_600_000L;
            syncContactsAt(retry);
            check("超过 24 小时且 404 退避到期后重试并发送空快照", host.contactsPosts.size() == 5
                    && host.contactsPosts.get(4).getBoolean("complete") && host.contactsPosts.get(4).getInt("offset") == 0
                    && host.contactsPosts.get(4).getInt("total") == 0 && host.contactsPosts.get(4).getJSONArray("contacts").isEmpty()
                    && host.getLong(syncedKey, 0) == retry);

            checkContactsFailureBranches(retry + day, retry, syncedKey, enabledKey);
            host.loginWxid = owner;
            host.friends.clear();
            host.friends.add(new MockFriend("manual_friend", "测试"));
            interp.eval("wcaiContactsSyncedOwner = wcaiSafeLoginWxid(); wcaiContactsSyncedAt = System.currentTimeMillis();");
            int beforeManual = host.contactsPosts.size();
            interp.eval("wcaiPollManualContacts();");
            check("无请求时不重复上传", host.contactsPosts.size() == beforeManual);
            host.manualId = "request-test";
            interp.eval("wcaiPollManualContacts();");
            check("手动同步绕过每日间隔，上传请求标识与代次", host.contactsPosts.size() == beforeManual + 1
                    && host.contactsPosts.get(beforeManual).optString("manual_id").equals("request-test")
                    && host.contactsPosts.get(beforeManual).optLong("sync_generation") == 3_000_000_000L);
            host.manualId = "";
        } finally {
            host.loginWxidAfterFriendList = null;
            host.loginWxidAfterContactsPost = null;
            host.loginWxid = owner;
            host.contactsStatus = 200;
            host.contactsFailureOffset = -1;
            host.friendListUnavailable = false;
            host.friends.clear();
            host.friends.addAll(defaultFriends);
            interp.eval("wcaiContactsSyncEnabled = true; wcaiSetRepliesEnabled(true);");
        }
    }

    private static void checkContactsFailureBranches(long due, long last, String syncedKey, String enabledKey) throws Exception {
        final long day = 86_400_000L;
        int postsBefore = host.contactsPosts.size();
        int readsBefore = host.friendListReads;
        try {
            interp.set("wcaiBridgeHost", "localhost");
            syncContactsAt(due);
            Object response = interp.eval("wcaiHttpPost(\"/v1/contacts\", new JSONObject().put(\"offset\", 0)"
                    + ".put(\"contacts\", new JSONArray()).toString(), 8000);");
            check("非 127.0.0.1 主机拒绝上传并标记 loopback_required", response == null
                    && "loopback_required".equals(interp.get("wcaiHttpLastError"))
                    && host.contactsPosts.size() == postsBefore && host.friendListReads == readsBefore);
        } finally {
            interp.set("wcaiBridgeHost", "127.0.0.1");
        }

        int bridgePort = ((Number) interp.get("wcaiBridgePort")).intValue();
        String exception = "invalid_port";
        String genericLog = "WeChatAI bridge exception: " + exception;
        int genericLogsBefore = Collections.frequency(host.logs, genericLog);
        long warningsBeforeException = contactWarnings(exception);
        try {
            interp.set("wcaiBridgePort", -1);
            syncContactsAt(due);
            check("通讯录 HTTP 异常仅记一条 WARN", contactWarnings(exception) == warningsBeforeException + 1
                    && Collections.frequency(host.logs, genericLog) == genericLogsBefore);
        } finally {
            interp.set("wcaiBridgePort", bridgePort);
        }
        readsBefore = host.friendListReads;

        due += 1_200_000L;
        host.friendListUnavailable = true;
        syncContactsAt(due);
        check("好友列表返回 null 时停止并保留上次同步时间", host.contactsPosts.size() == postsBefore
                && host.friendListReads == readsBefore + 1 && host.getLong(syncedKey, 0) == last
                && contactWarnings("friend_list_unavailable") == 1);
        host.friendListUnavailable = false;
        syncContactsAt(due + 600_000L);
        check("好友列表异常时下一心跳不重读", host.friendListReads == readsBefore + 1);
        due += 2_400_000L;

        try {
            interp.eval("wcaiContactsSyncEnabled = false; wcaiSaveConfig(); wcaiContactsSyncEnabled = true; wcaiLoadConfig();");
            readsBefore = host.friendListReads;
            syncContactsAt(due);
            check("保存并重载配置后通讯录开关仍关闭", "false".equals(host.config.get(enabledKey))
                    && Boolean.FALSE.equals(interp.get("wcaiContactsSyncEnabled"))
                    && host.contactsPosts.size() == postsBefore && host.friendListReads == readsBefore);
        } finally {
            interp.eval("wcaiContactsSyncEnabled = true; wcaiSaveConfig();");
        }

        for (int i = 0; i < 401; i++) host.friends.add(new MockFriend("batch_fixture_" + i, ""));
        host.contactsFailureOffset = 200;
        host.contactsStatus = 500;
        syncContactsAt(due);
        check("第二批返回 500 时停止第三批且不记成功", host.contactsPosts.size() == postsBefore + 2
                && host.contactsPosts.get(postsBefore + 1).getInt("offset") == 200
                && host.getLong(syncedKey, 0) == last && contactWarnings("HTTP 500") == 1);

        readsBefore = host.friendListReads;
        syncContactsAt(due + 600_000L);
        check("500 后下一心跳跳过好友读取", host.friendListReads == readsBefore);
        due += 3_600_000L;
        syncContactsAt(due);
        check("连续 500 到期重试且短退避封顶 60 分钟", host.friendListReads == readsBefore + 1
                && ((Number) interp.get("wcaiContactsBackoffUntil")).longValue() == due + 3_600_000L);
        due += 3_600_000L;
        postsBefore = host.contactsPosts.size();
        host.contactsStatus = 409;
        syncContactsAt(due);
        check("第二批返回 409 时停止、仅记一条 stale_generation WARN 且不记成功", host.contactsPosts.size() == postsBefore + 2
                && host.contactsPosts.get(postsBefore + 1).optLong("sync_generation", -1) == host.contactsGeneration
                && host.getLong(syncedKey, 0) == last && contactWarnings("stale_generation") == 1);

        postsBefore = host.contactsPosts.size();
        Long defaultGeneration = host.contactsGeneration;
        try {
            host.contactsStatus = 200;
            host.contactsGeneration = null;
            syncContactsAt(due + 1);
            check("409 后下一次心跳从首批重试并兼容无 generation 的 App", host.contactsPosts.size() == postsBefore + 3
                    && host.contactsPosts.get(postsBefore).getInt("offset") == 0
                    && !host.contactsPosts.get(postsBefore + 2).has("sync_generation")
                    && host.getLong(syncedKey, 0) == due + 1);
        } finally {
            host.contactsGeneration = defaultGeneration;
        }

        host.friends.clear();
        host.contactsFailureOffset = -1;
        host.contactsStatus = 401;
        long attemptAt = due + 1 + day;
        boolean backoffSteps = true;
        boolean silentSkips = true;
        for (long delay : new long[]{3_600_000L, 21_600_000L, day, day}) {
            postsBefore = host.contactsPosts.size();
            long warningsBefore = contactWarnings("HTTP 401");
            syncContactsAt(attemptAt);
            backoffSteps &= host.contactsPosts.size() == postsBefore + 1
                    && ((Number) interp.get("wcaiContactsBackoffUntil")).longValue() == attemptAt + delay
                    && contactWarnings("HTTP 401") == warningsBefore + 1
                    && host.getLong(syncedKey, 0) == due + 1;
            readsBefore = host.friendListReads;
            int logsBefore = host.logs.size();
            syncContactsAt(attemptAt + delay - 1);
            silentSkips &= host.contactsPosts.size() == postsBefore + 1
                    && host.friendListReads == readsBefore && host.logs.size() == logsBefore;
            attemptAt += delay;
        }
        check("401 退避按 1 小时、6 小时、24 小时递增并封顶", backoffSteps);
        check("401 退避期间跳过读取、上传和日志", silentSkips);
        host.contactsStatus = 200;
        syncContactsAt(attemptAt);
        check("通讯录整轮成功后清零退避计时和阶梯", host.getLong(syncedKey, 0) == attemptAt
                && ((Number) interp.get("wcaiContactsBackoffUntil")).longValue() == 0L
                && ((Number) interp.get("wcaiContactsBackoffStep")).intValue() == 0);

        attemptAt += day;
        host.contactsStatus = 429;
        for (long delay : new long[]{1_200_000L, 2_400_000L, 3_600_000L}) {
            readsBefore = host.friendListReads;
            syncContactsAt(attemptAt);
            syncContactsAt(attemptAt + delay - 1);
            check("429 退避期间只读取一次，延迟 " + delay, host.friendListReads == readsBefore + 1
                    && ((Number) interp.get("wcaiContactsBackoffUntil")).longValue() == attemptAt + delay);
            attemptAt += delay;
        }
        String previous = host.loginWxid;
        host.loginWxid = "different_owner";
        host.contactsStatus = 200;
        syncContactsAt(attemptAt - 1);
        check("切号清除退避并立即同步新账号", host.getLong(syncedKey, 0) == attemptAt - 1
                && host.loginWxid.equals(interp.get("wcaiContactsSyncedOwner")));
        host.loginWxid = previous;
        interp.eval("wcaiContactsFailed(" + attemptAt + "L, \"SocketTimeoutException\");");
        check("超时从 20 分钟退避开始", ((Number) interp.get("wcaiContactsBackoffUntil")).longValue()
                == attemptAt + 1_200_000L);
    }

    private static long contactWarnings(String failure) {
        synchronized (host.logs) {
            return Collections.frequency(host.logs, "WARN 联系人同步失败: " + failure);
        }
    }

    private static void syncContactsAt(long now) throws Exception {
        interp.eval("wcaiSyncContactsAt(" + now + "L, null);");
    }

    static void checkReviewRegressions(int bridgePort) throws Exception {
        Thread worker = (Thread) interp.get("wcaiWorkerThread");
        // #02 群展示名缺失 / 抛异常 / 泄露私密备注 -> 退化为确定性成员别名；群名不读取私密备注
        MockFriend gf = new MockFriend("wxid_g1", "公开群名1", "绝密备注G1");
        host.friends.add(gf);
        MockGroup mg = new MockGroup("grp_p2@chatroom", "公开群标题", "绝密群备注");
        host.groups.add(mg);
        String gRoom = "grp_p2@chatroom";
        try {
            host.groupDisplayNames.put(gRoom + "\u0000wxid_g1", "");
            String emptyAlias = (String) interp.eval("wcaiGroupMemberDisplayName(\"wxid_g1\", \"" + gRoom + "\");");
            check("#02 群展示名为空时返回确定性成员别名",
                emptyAlias.startsWith("成员") && emptyAlias.length() == 8 && !emptyAlias.contains("绝密备注"));

            host.groupDisplayError = new RuntimeException("db error");
            String errAlias = (String) interp.eval("wcaiGroupMemberDisplayName(\"wxid_g1\", \"" + gRoom + "\");");
            host.groupDisplayError = null;
            check("#02 群展示名抛异常时返回相同确定性别名", emptyAlias.equals(errAlias));

            host.groupDisplayNames.put(gRoom + "\u0000wxid_g1", "绝密备注G1");
            String remarkAlias = (String) interp.eval("wcaiGroupMemberDisplayName(\"wxid_g1\", \"" + gRoom + "\");");
            check("#02 群展示名泄露私密备注时自动剥离并退化", emptyAlias.equals(remarkAlias));

            // 历史消息与入站群消息同样剥离私密备注
            MockMsg leakHist = new MockMsg(++msgIdSeq, gRoom, "wxid_g1", false, "历史私密备注句", System.currentTimeMillis() - 5000);
            leakHist.groupChat = true;
            host.history.add(leakHist);
            host.lastEventBody = "";
            deliver(msg(gRoom, "wxid_g1", false, true, "看群消息", true));
            boolean gReplied = waitUntil(() -> sentTo(gRoom) == 1, 8000);
            check("#02 群入站及历史均不泄露私密备注",
                gReplied && !host.lastEventBody.contains("绝密备注G1") && !host.lastEventBody.contains("绝密群备注"));
            host.history.remove(leakHist);

            String gNameA = (String) interp.eval("wcaiGroupName(\"" + gRoom + "\", \"wxid_self\");");
            check("#02 群名只读公开群名且不读私密群备注", "公开群标题".equals(gNameA));
        } finally {
            host.groupDisplayError = null;
            host.groupDisplayNames.clear();
            host.friends.remove(gf);
            host.groups.remove(mg);
        }

        // #03 账号切换中止在途请求 / 多段发送 / A->B->A 代次失效
        String origLogin = host.loginWxid;
        try {
            long genA1 = ((Number) interp.eval("wcaiCurrentLoginGen(\"wxid_A\");")).longValue();
            host.loginWxid = "wxid_B";
            long genB = ((Number) interp.eval("wcaiCurrentLoginGen(\"wxid_B\");")).longValue();
            host.loginWxid = "wxid_A";
            long genA2 = ((Number) interp.eval("wcaiCurrentLoginGen(\"wxid_A\");")).longValue();
            check("#03 A->B->A 切回必须生成新代次且旧代次失效",
                genB > genA1 && genA2 > genB && Boolean.FALSE.equals(interp.eval("wcaiIsSameLoginSession(\"wxid_A\", " + genA1 + "L);")));

            // 在途 HTTP 等待期间切号：响应到达后绝不发送回复
            host.loginWxid = origLogin;
            interp.eval("wcaiCurrentLoginGen(\"" + origLogin + "\");");
            CountDownLatch holdBridge = new CountDownLatch(1);
            host.releaseEvent = holdBridge;
            int beforeSwHttp = host.eventCount;
            try {
                deliver(msg("wxid_sw_http", "wxid_sw_http", false, false, "在途切号测试", false));
                check("#03 在途请求已到达桥接", waitUntil(() -> host.eventCount == beforeSwHttp + 1, 5000));
                host.loginWxid = "wxid_switched_mid_http";
            } finally {
                host.releaseEvent = null;
                holdBridge.countDown();
            }
            Thread.sleep(600);
            check("#03 在途期间切号不得向旧会话发消息", awaitWorkerPoll(worker) && sentTo("wxid_sw_http") == 0);

            // 多段发送中途切号：第 1 段发完切号后，第 2 段必须中止
            host.loginWxid = origLogin;
            interp.eval("wcaiCurrentLoginGen(\"" + origLogin + "\");");
            host.replyMode = "multi";
            host.afterSendText = t -> {
                if ("wxid_sw_multi".equals(t)) host.loginWxid = "wxid_switched_mid_send";
            };
            try {
                deliver(msg("wxid_sw_multi", "wxid_sw_multi", false, false, "多段切号测试", false));
                check("#03 多段发送中途切号仅发首段并中止后续段",
                    waitUntil(() -> sentTo("wxid_sw_multi") >= 1, 5000) && awaitWorkerPoll(worker) && sentTo("wxid_sw_multi") == 1);
            } finally {
                host.afterSendText = null;
                host.replyMode = "reply";
            }
        } finally {
            host.loginWxid = origLogin;
            interp.eval("wcaiCurrentLoginGen(\"" + origLogin + "\");");
        }

        // #09 非回环 host 与非法端口在 connect 前拒绝，/ai bind 拒绝远程地址
        try {
            for (String badHost : List.of("192.168.1.5", "evil.com", "localhost")) {
                interp.set("wcaiBridgeHost", badHost);
                Object pingRes = interp.eval("wcaiHttpRequest(\"GET\", \"/v1/ping\", \"\", 1000);");
                check("#09 拒绝非回环主机 " + badHost,
                    pingRes == null && "loopback_required".equals(interp.get("wcaiHttpLastError")));
            }
            interp.set("wcaiBridgeHost", "127.0.0.1");
            for (int badPort : new int[]{0, -1, 70000}) {
                interp.set("wcaiBridgePort", badPort);
                Object pingRes = interp.eval("wcaiHttpRequest(\"GET\", \"/v1/ping\", \"\", 1000);");
                check("#09 拒绝非法端口 " + badPort, pingRes == null);
            }
            interp.set("wcaiBridgePort", bridgePort);
            host.sent.clear();
            deliver(msg("wxid_friend", "wxid_self", true, false, "/ai bind 192.168.1.5:18765", false));
            boolean bindReplied = waitUntil(() -> host.sent.size() >= 1, 5000);
            check("#09 /ai bind 拒绝远程地址并保持原地址",
                bindReplied && host.sent.get(0).text.contains("拒绝设置") && "127.0.0.1".equals(interp.get("wcaiBridgeHost")));
        } finally {
            interp.set("wcaiBridgeHost", "127.0.0.1");
            interp.set("wcaiBridgePort", bridgePort);
        }

        // #22 /ai test 仅走 sendText、后台 0 toast
        host.toasts.clear();
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_self", true, false, "/ai test", false));
        boolean testCmdReplied = waitUntil(() -> host.sent.size() >= 1, 5000);
        check("#22 /ai test 走聊天回复且无后台 toast",
            testCmdReplied && host.sent.get(0).text.contains("连接成功") && host.toasts.isEmpty());

        // #23 XML DOM 严格解析：>16KiB CDATA、CDATA内含</appmsg>、131072/131073 边界、截断XML、Unicode 前缀
        String bigPad = "内容".repeat(9000); // > 18,000 chars
        String largeCdataXml = "<msg><appmsg><title><![CDATA[大图文" + bigPad + "]]></title><type>5</type><url>https://ex.com/big</url></appmsg></msg>";
        interp.set("testLinkXml", largeCdataXml);
        String largeRes = (String) interp.eval("wcaiExtractLinkContent(testLinkXml, true);");
        check("#23 超过 16KiB 的合法 CDATA 链接卡片可解析", largeRes.contains("https://ex.com/big") && largeRes.contains("大图文"));

        String trapCdataXml = "<msg><appmsg><title><![CDATA[标题含</appmsg>闭合标记]]></title><type>5</type><url>https://ex.com/trap</url></appmsg></msg>";
        interp.set("testLinkXml", trapCdataXml);
        String trapRes = (String) interp.eval("wcaiExtractLinkContent(testLinkXml, true);");
        check("#23 CDATA 内 </appmsg> 不导致提前截断", trapRes.contains("标题含</appmsg>闭合标记") && trapRes.contains("https://ex.com/trap"));

        String baseSmall = "<msg><appmsg><title>T</title><type>5</type><url>https://ex.com/b</url></appmsg></msg>";
        int padNeeded = 131072 - baseSmall.length();
        String exact131k = " ".repeat(padNeeded) + baseSmall;
        String over131k = " " + exact131k;
        interp.set("testExactXml", exact131k);
        interp.set("testOverXml", over131k);
        String res131k = (String) interp.eval("wcaiExtractLinkContent(testExactXml, true);");
        String resOver = (String) interp.eval("wcaiExtractLinkContent(testOverXml, true);");
        check("#23 严格遵守 131072 上限且超过即拒绝", res131k.contains("https://ex.com/b") && "".equals(resOver));

        interp.set("testTruncatedXml", "<msg><appmsg><title>未闭合");
        check("#23 截断 XML 拒绝（无正则兜底猜测）", "".equals(interp.eval("wcaiExtractLinkContent(testTruncatedXml, true);")));

        String unicodePrefixXml = "\u0130".repeat(32) + baseSmall;
        interp.set("testUnicodeXml", unicodePrefixXml);
        String unicodeRes = (String) interp.eval("wcaiExtractLinkContent(testUnicodeXml, true);");
        check("#23 Unicode 变长前缀不破坏标签偏移扫描", unicodeRes.contains("https://ex.com/b"));
        interp.unset("testLinkXml");
        interp.unset("testExactXml");
        interp.unset("testOverXml");
        interp.unset("testTruncatedXml");
        interp.unset("testUnicodeXml");
    }

    static void checkQuietHoursDuringReplies() throws Exception {
        Thread worker = (Thread) interp.get("wcaiWorkerThread");
        interp.set("wcaiQuietHours", "22:00-06:00");
        try {
            Calendar.minuteOfDay = 21 * 60 + 59;
            int before = host.eventCount;
            CountDownLatch release = new CountDownLatch(1);
            host.releaseEvent = release;
            boolean posted;
            try {
                deliver(msg("wxid_quiet_first", "wxid_quiet_first", false, false, "等模型时进入静默", false));
                posted = waitUntil(() -> host.eventCount == before + 1, 5000);
                Calendar.minuteOfDay = 22 * 60;
            } finally {
                host.releaseEvent = null;
                release.countDown();
            }
            check("模型等待期间进入静默，跳过首段",
                posted && awaitWorkerPoll(worker) && sentTo("wxid_quiet_first") == 0);

            for (String mode : List.of("multi", "media")) {
                String talker = "wxid_quiet_" + mode;
                Calendar.minuteOfDay = 21 * 60 + 59;
                host.replyMode = mode;
                host.afterSendText = recipient -> {
                    if (talker.equals(recipient)) Calendar.minuteOfDay = 22 * 60;
                };
                deliver(msg(talker, talker, false, false, "发送首段后进入静默", false));
                boolean crossed = waitUntil(() -> Calendar.minuteOfDay == 22 * 60, 5000);
                boolean finished = crossed && awaitWorkerPoll(worker);
                if ("multi".equals(mode)) {
                    check("分段等待期间进入静默，跳过余段", finished && sentTo(talker) == 1);
                } else {
                    check("媒体等待期间进入静默，跳过图片", finished && sentTo(talker) == 1
                        && host.sentImages.stream().noneMatch(sent -> talker.equals(sent.talker)));
                }
            }

            host.afterSendText = null;
            host.replyMode = "reply";
            Calendar.minuteOfDay = 6 * 60;
            String talker = "wxid_quiet_media";
            long sentBefore = sentTo(talker);
            deliver(msg(talker, talker, false, false, "静默结束后恢复回复", false));
            check("静默结束后新事件恢复发送",
                waitUntil(() -> sentTo(talker) == sentBefore + 1, 8000) && awaitWorkerPoll(worker));
        } finally {
            host.releaseEvent = null;
            host.afterSendText = null;
            host.replyMode = "reply";
            Calendar.minuteOfDay = -1;
            interp.set("wcaiQuietHours", "");
        }
    }

    static boolean awaitWorkerPoll(Thread worker) throws Exception {
        return waitUntil(() -> Arrays.stream(worker.getStackTrace())
            .anyMatch(frame -> "java.util.concurrent.LinkedBlockingQueue".equals(frame.getClassName())
                && "poll".equals(frame.getMethodName())), 5000);
    }

    static void checkSlowResponseDeadline(int bridgePort) throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            AtomicInteger requests = new AtomicInteger();
            AtomicInteger ticks = new AtomicInteger();
            Thread server = new Thread(() -> {
                try (Socket socket = listener.accept()) {
                    requests.incrementAndGet();
                    socket.setSoTimeout(3000);
                    BufferedReader headers = new BufferedReader(new InputStreamReader(
                        socket.getInputStream(), StandardCharsets.UTF_8));
                    String line;
                    while ((line = headers.readLine()) != null && !line.isEmpty()) { }
                    OutputStream out = socket.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.UTF_8));
                    for (int i = 0; i < 40; i++) {
                        out.write(' ');
                        out.flush();
                        ticks.incrementAndGet();
                        Thread.sleep(75);
                    }
                } catch (IOException ignored) {
                    // 客户端达到读取期限后主动关闭连接。
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                try {
                    listener.setSoTimeout(250);
                    try (Socket ignored = listener.accept()) { requests.incrementAndGet(); }
                } catch (SocketTimeoutException expected) {
                    // 本次 POST 失败后没有重连。
                } catch (IOException ignored) { }
            }, "slow-bridge-test");
            server.setDaemon(true);
            server.start();
            try {
                interp.set("wcaiBridgePort", listener.getLocalPort());
                long start = System.nanoTime();
                Object result = interp.eval("wcaiHttpPost(\"/v1/event\", \"{}\", 700);");
                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                server.join(4000);
                check("慢速分块响应受读取总期限限制且 POST 不重试",
                    result == null && "SocketTimeoutException".equals(interp.get("wcaiHttpLastError"))
                        && elapsedMs >= 500 && elapsedMs < 2500 && ticks.get() >= 2
                        && !server.isAlive() && requests.get() == 1);
            } finally {
                interp.set("wcaiBridgePort", bridgePort);
            }
        }
    }

    static void checkStalledRequestDeadline(int bridgePort) throws Exception {
        CountDownLatch accepted = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ServerSocket listener = new ServerSocket()) {
            listener.setReceiveBufferSize(1024);
            listener.bind(new java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0));
            listener.setSoTimeout(5000);
            Thread server = new Thread(() -> {
                try (Socket socket = listener.accept()) {
                    socket.setReceiveBufferSize(1024);
                    accepted.countDown();
                    // 不读取任何数据，也不响应。兜底释放旧客户端的阻塞写。
                    release.await(6, TimeUnit.SECONDS);
                } catch (IOException ignored) {
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }, "stalled-request-test");
            server.setDaemon(true);
            server.start();
            try {
                interp.set("wcaiBridgePort", listener.getLocalPort());
                interp.set("testStalledBody", "A".repeat(2 * 1024 * 1024));
                long start = System.nanoTime();
                Object result = interp.eval("wcaiHttpRequest(\"POST\", \"/v1/event\", testStalledBody, 1500);");
                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                check("对端停止读取时 2 MiB POST 按总期限退出（" + elapsedMs + " ms）",
                    accepted.getCount() == 0 && server.isAlive() && result == null
                        && "SocketTimeoutException".equals(interp.get("wcaiHttpLastError"))
                        && elapsedMs >= 1200 && elapsedMs <= 4500);
            } finally {
                interp.set("wcaiBridgePort", bridgePort);
                interp.unset("testStalledBody");
                release.countDown();
                listener.close();
                server.join(1000);
            }
        }
        String talker = "wxid_post_timeout_next";
        deliver(msg(talker, talker, false, false, "请求超时后的文本", false));
        check("请求写入超时后 worker 仍能处理文本", waitUntil(() -> sentTo(talker) == 1, 8000));
    }

    static void checkLinkCards() throws Exception {
        // 1. 私聊 isLink() 公众号文章卡片（含 CDATA 与 &amp; 实体）
        String linkXml = "<msg><appmsg appid=\"\" sdkver=\"0\">"
            + "<title><![CDATA[AI 时代的新变化]]></title>"
            + "<des><![CDATA[深度解析最新进展]]></des>"
            + "<type>5</type>"
            + "<url><![CDATA[https://mp.weixin.qq.com/s/demo?a=1&amp;b=2]]></url>"
            + "</appmsg></msg>";
        MockMsg linkMsg = new MockMsg(++msgIdSeq, "wxid_link_1", "wxid_link_1", false, linkXml, System.currentTimeMillis());
        linkMsg.msgType = "link";
        host.lastEventBody = "";
        deliver(linkMsg);
        boolean linkReplied = waitUntil(() -> sentTo("wxid_link_1") == 1, 8000);
        JSONObject linkEv = linkReplied && !host.lastEventBody.isEmpty() ? new JSONObject(host.lastEventBody).optJSONObject("message") : null;
        String linkText = linkEv == null ? "" : linkEv.optString("text", "");
        check("私聊 isLink 卡片触发并提取标题摘要链接",
            linkReplied && linkEv != null
                && "text".equals(linkEv.optString("msg_type"))
                && linkText.contains("AI 时代的新变化")
                && linkText.contains("深度解析最新进展")
                && linkText.contains("https://mp.weixin.qq.com/s/demo?a=1&b=2"));

        // 2. 私聊 isApp() 网页链接卡片（含未转义 & 触发正则兜底，忽略嵌套 mmreader）
        String appFallbackXml = "wxid_link_2:\n<msg><appmsg appid=\"wxa\" sdkver=\"0\">"
            + "<title>产品发布会直播</title>"
            + "<des>新品亮点汇总</des>"
            + "<type>5</type>"
            + "<url>https://example.com/live?id=9&lang=zh</url>"
            + "<mmreader><category><item><title>嵌套标题</title><url>https://nested.invalid/1</url></item></category></mmreader>"
            + "</appmsg></msg>";
        MockMsg appLinkMsg = new MockMsg(++msgIdSeq, "wxid_link_2", "wxid_link_2", false, appFallbackXml, System.currentTimeMillis());
        appLinkMsg.msgType = "app";
        host.lastEventBody = "";
        deliver(appLinkMsg);
        boolean appReplied = waitUntil(() -> sentTo("wxid_link_2") == 1, 8000);
        JSONObject appEv = appReplied && !host.lastEventBody.isEmpty() ? new JSONObject(host.lastEventBody).optJSONObject("message") : null;
        String appText = appEv == null ? "" : appEv.optString("text", "");
        check("私聊 isApp type=5 未转义 URL 走兜底解析",
            appReplied && appEv != null
                && "text".equals(appEv.optString("msg_type"))
                && appText.contains("产品发布会直播")
                && appText.contains("https://example.com/live?id=9&lang=zh")
                && !appText.contains("nested.invalid"));

        // 3. 小程序(type=33)、文件(type=6)、DOCTYPE 恶意 XML 与自己发出的卡片不触发
        int eventsBeforeIgnored = host.eventCount;
        MockMsg miniApp = new MockMsg(++msgIdSeq, "wxid_link_ignored", "wxid_link_ignored", false,
            "<msg><appmsg><title>小程序</title><type>33</type><url>https://example.com/mp</url></appmsg></msg>", System.currentTimeMillis());
        miniApp.msgType = "app";
        deliver(miniApp);

        MockMsg fileApp = new MockMsg(++msgIdSeq, "wxid_link_ignored", "wxid_link_ignored", false,
            "<msg><appmsg><title>report.pdf</title><type>6</type><url>https://example.com/f</url></appmsg></msg>", System.currentTimeMillis());
        fileApp.msgType = "app";
        deliver(fileApp);

        MockMsg dtdLink = new MockMsg(++msgIdSeq, "wxid_link_ignored", "wxid_link_ignored", false,
            "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]><msg><appmsg><title>xxe</title><type>5</type><url>https://example.com/x</url></appmsg></msg>",
            System.currentTimeMillis());
        dtdLink.msgType = "link";
        deliver(dtdLink);

        MockMsg selfLink = new MockMsg(++msgIdSeq, "wxid_link_self", "wxid_self", true, linkXml, System.currentTimeMillis());
        selfLink.msgType = "link";
        deliver(selfLink);

        Thread.sleep(1000);
        check("非网页 AppMsg、DOCTYPE 卡片及自己发出的卡片不触发",
            host.eventCount == eventsBeforeIgnored
                && sentTo("wxid_link_ignored") == 0
                && sentTo("wxid_link_self") == 0);

        // 4. 群聊 at_me 模式：单发链接卡片不打扰，后续 @我 文本消息可从 history 读到链接
        String groupTalker = "linkgroup@chatroom";
        MockMsg groupCard = new MockMsg(++msgIdSeq, groupTalker, "wxid_friend", false, linkXml, System.currentTimeMillis() - 5000);
        groupCard.groupChat = true;
        groupCard.atMe = false;
        groupCard.msgType = "link";
        host.history.add(groupCard);
        try {
            deliver(groupCard);
            Thread.sleep(800);
            int afterCardEvents = host.eventCount;
            host.lastEventBody = "";
            deliver(msg(groupTalker, "wxid_friend", false, true, "帮我看看上面那篇文章", true));
            boolean groupReplied = waitUntil(() -> sentTo(groupTalker) == 1, 8000);
            String histStr = host.lastEventBody.isEmpty() ? "" : new JSONObject(host.lastEventBody).optJSONArray("history").toString();
            check("群聊链接卡片在 at_me 下不误触且进入历史供后续 @我 读取",
                afterCardEvents == eventsBeforeIgnored && groupReplied
                    && histStr.contains("[链接] AI 时代的新变化 https://mp.weixin.qq.com/s/demo?a=1&b=2"));
        } finally {
            host.history.remove(groupCard);
        }
    }

    static String voiceFixturePath(String id) throws Exception {
        String hash = HexFormat.of().formatHex(java.security.MessageDigest.getInstance("MD5")
            .digest(id.getBytes(StandardCharsets.UTF_8)));
        return "voice2/" + hash.substring(0, 2) + "/" + hash.substring(2, 4) + "/msg_" + id + ".amr";
    }

    static MockMsg msg(String talker, String sender, boolean send, boolean group, String content, boolean atMe) {
        MockMsg m = new MockMsg(++msgIdSeq, talker, sender, send, content, System.currentTimeMillis());
        m.groupChat = group;
        m.atMe = atMe;
        return m;
    }

    static MockMsg mediaMsg(String talker, String sender, boolean send, boolean group, String type, boolean atMe) {
        MockMsg m = new MockMsg(++msgIdSeq, talker, sender, send, "", System.currentTimeMillis());
        m.msgType = type;
        m.groupChat = group;
        m.atMe = atMe;
        return m;
    }

    static void deliver(MockMsg m) throws Exception {
        interp.set("__testMsg", m);
        interp.eval("onHandleMsg(__testMsg);", interp.getNameSpace());
    }

    interface Cond { boolean ok() throws Exception; }

    static boolean waitUntil(Cond cond, long timeoutMs) throws Exception {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (cond.ok()) return true;
            Thread.sleep(50);
        }
        return false;
    }

    static void check(String name, boolean ok) {
        if (ok) {
            passed++;
            System.out.println("PASS " + name);
        } else {
            failures.add(name);
            System.out.println("FAIL " + name);
        }
    }
}
