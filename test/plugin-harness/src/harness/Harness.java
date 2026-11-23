package harness;

import bsh.Interpreter;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;

/** WeChatAI WAuxiliary 插件 JVM 仿真测试 */
public class Harness {
    static final MockHost host = MockHost.INSTANCE;
    static Interpreter interp;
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
        interp.set("cacheDir", Files.createTempDirectory("wcai-cache").toString());

        String prelude = new String(Files.readAllBytes(preludeFile), StandardCharsets.UTF_8);
        interp.eval(prelude, interp.getNameSpace());
        runtime.evalFile("main.java");
        interp.eval("onLoad();", interp.getNameSpace());

        // 1. onLoad 后应自动从 App 同步配置并上报心跳
        boolean synced = waitUntil(() -> host.logs.stream().anyMatch(l -> l.contains("已从 App 同步配置")), 8000);
        check("onLoad 自动同步配置", synced);
        boolean heartbeat = waitUntil(() -> host.logs.stream().anyMatch(l -> l.contains("心跳") || host.config.containsKey("wcai_last_sync_at")), 8000);
        check("onLoad 上报心跳/同步时间", heartbeat);

        // 2. 私聊消息触发回复
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "在吗？", false));
        boolean replied = waitUntil(() -> host.sent.size() >= 1, 8000);
        check("私聊消息触发自动回复", replied);
        if (replied) {
            check("回复内容来自桥接响应", host.sent.get(0).text.contains(realMode ? "小满" : "你好呀"));
            check("回复发往正确会话", "wxid_friend".equals(host.sent.get(0).talker));
            if (!realMode) {
                JSONObject ev = new JSONObject(host.lastEventBody);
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
        interp.set("wcaiQuietHours", "00:00-23:59");
        host.sent.clear();
        deliver(msg("wxid_friend", "wxid_friend", false, false, "静默时段的消息", false));
        Thread.sleep(1500);
        check("静默时段不回复", host.sent.isEmpty());
        interp.set("wcaiQuietHours", "");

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
        deliver(msg("wxid_friend", "wxid_friend", false, false, "error测试", false));
        waitUntil(() -> !host.notifications.isEmpty(), 5000);
        check("App 返回错误时通知提醒", !host.notifications.isEmpty());
        host.replyMode = "reply";
        }

        // 10. 多段回复 + 回复前缀（仅 mock 模式）
        if (!realMode) {
        host.replyMode = "multi";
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

        // 11. 去重：同一条消息重复投递只处理一次
        host.sent.clear();
        MockMsg dup = msg("wxid_friend", "wxid_friend", false, false, "重复消息", false);
        deliver(dup);
        waitUntil(() -> host.sent.size() >= 1, 8000);
        int before = host.sent.size();
        deliver(dup);
        Thread.sleep(1500);
        check("重复消息去重", host.sent.size() == before);

        // 12. 卸载清理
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

    static MockMsg msg(String talker, String sender, boolean send, boolean group, String content, boolean atMe) {
        MockMsg m = new MockMsg(++msgIdSeq, talker, sender, send, content, System.currentTimeMillis());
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