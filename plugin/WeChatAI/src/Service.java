// WeChatAI 插件运行时与服务
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

Thread wcaiWorkerThread = null;
boolean wcaiWorkerStop = false;
LinkedBlockingQueue wcaiQueue = null;
ConcurrentHashMap wcaiRateMap = null;
HashMap wcaiSeenMsgs = null;
long wcaiSeenCleanAt = 0L;
long wcaiReplyCount = 0L;

void wcaiInitRuntime() {
    wcaiQueue = new LinkedBlockingQueue();
    wcaiRateMap = new ConcurrentHashMap();
    wcaiSeenMsgs = new HashMap();
    wcaiSeenCleanAt = 0L;
    wcaiWorkerStop = false;
}

void wcaiOnLoad() {
    wcaiLoadConfig();
    wcaiInitRuntime();
    log(pluginName + " v" + pluginVersion + " 已加载 · 构建 media-b · 桥接 " + wcaiBridgeAddress() + " · 登录 " + wcaiSafeLoginWxid());
    if (!wcaiEnabled) log("WeChatAI 当前为停用状态（/ai on 或在设置中开启）");
    // 所有脚本调用都集中到 worker 单线程（BeanShell 解释器锁不可重入跨线程，独立定时线程会阻塞 worker）
    wcaiWorkerThread = new Thread(new Runnable() {
        public void run() {
            wcaiWorkerLoop();
        }
    });
    wcaiWorkerThread.start();
    wcaiEnqueueSync();
}

void wcaiOnUnload() {
    wcaiWorkerStop = true;
    try { if (wcaiWorkerThread != null) wcaiWorkerThread.interrupt(); } catch (Throwable t) {}
    wcaiWorkerThread = null;
    wcaiQueue = null;
    wcaiRateMap = null;
    wcaiSeenMsgs = null;
    log(pluginName + " 已卸载，运行时已清理");
}

void wcaiEnqueueSync() {
    try {
        if (wcaiQueue == null) return;
        JSONObject job = new JSONObject();
        job.put("kind", "sync");
        wcaiQueue.offer(job);
    } catch (Throwable t) {}
}

/** 由 worker 线程在队列空闲 tick 时调用（同一线程内执行，避免解释器锁竞争） */
void wcaiRunPeriodicTick() {
    try {
        long now = System.currentTimeMillis();
        if (wcaiSyncFromApp && now - wcaiLastSyncAt > 1800000L) {
            wcaiEnqueueSync();
        }
        if (now - wcaiLastHeartbeatAt > 600000L) {
            wcaiSendHeartbeat();
        }
    } catch (Throwable t) {
        log("WeChatAI 定时任务异常: " + t);
    }
}

void wcaiWorkerLoop() {
    while (!wcaiWorkerStop) {
        try {
            Object item = null;
            try {
                item = wcaiQueue.poll(60000L, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (InterruptedException ie) {
                break;
            }
            if (wcaiWorkerStop) break;
            if (item == null) {
                wcaiRunPeriodicTick();
                continue;
            }
            JSONObject job = (JSONObject) item;
            String kind = job.optString("kind", "");
            if ("sync".equals(kind)) {
                wcaiSyncConfigFromApp();
                wcaiSendHeartbeat();
                wcaiSelfTestSend();
            } else if ("event".equals(kind)) {
                wcaiWorker(job);
            }
        } catch (InterruptedException ie) {
            break;
        } catch (Throwable t) {
            log("WeChatAI worker 异常: " + t);
        }
    }
}

boolean wcaiSeenMsg(long msgId) {
    if (msgId == 0L) return false;
    long now = System.currentTimeMillis();
    if (now - wcaiSeenCleanAt > 600000L) {
        wcaiSeenCleanAt = now;
        try {
            Iterator it = wcaiSeenMsgs.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry e = (Map.Entry) it.next();
                long t = 0L;
                try { t = Long.parseLong(String.valueOf(e.getValue())); } catch (Throwable t2) {}
                if (now - t > 1800000L) it.remove();
            }
        } catch (Throwable t) {}
    }
    if (wcaiSeenMsgs.containsKey(String.valueOf(msgId))) return true;
    wcaiSeenMsgs.put(String.valueOf(msgId), String.valueOf(now));
    return false;
}

boolean wcaiRateAllowed(String talker) {
    if (wcaiRateLimit <= 0) return true;
    long now = System.currentTimeMillis();
    try {
        ArrayList arr = (ArrayList) wcaiRateMap.get(talker);
        if (arr == null) {
            arr = new ArrayList();
            ArrayList existing = (ArrayList) wcaiRateMap.putIfAbsent(talker, arr);
            if (existing != null) arr = existing;
        }
        int i = arr.size() - 1;
        while (i >= 0) {
            long t = Long.parseLong(String.valueOf(arr.get(i)));
            if (now - t > 60000L) arr.remove(i);
            i--;
        }
        if (arr.size() >= wcaiRateLimit) return false;
        arr.add(String.valueOf(now));
        return true;
    } catch (Throwable t) {
        return true;
    }
}

boolean wcaiShouldTrigger(Object m, String talker, String sender, String content, boolean isGroup, boolean isMedia) {
    if (wcaiCsvContains(wcaiBlacklistUsers, sender)) return false;
    if (isGroup) {
        if (wcaiCsvContains(wcaiBlacklistGroups, talker)) return false;
        if (!wcaiGroupEnabled) return false;
        if (wcaiWhitelistGroups != null && wcaiWhitelistGroups.length() > 0 && !wcaiCsvContains(wcaiWhitelistGroups, talker)) return false;
        if (isMedia) {
            // 图片/表情包在群聊中仅 @我 时触发（微信图片消息本身无法携带 @，实际很少出现）
            return wcaiSafeIsAtMe(m);
        }
        String mode = wcaiGroupTriggerMode == null ? "at_me" : wcaiGroupTriggerMode;
        if ("all".equals(mode)) return true;
        if ("keyword".equals(mode)) {
            return wcaiKeyword != null && wcaiKeyword.length() > 0 && content.indexOf(wcaiKeyword) >= 0;
        }
        if ("prefix".equals(mode)) {
            return wcaiPrefix != null && wcaiPrefix.length() > 0 && content.startsWith(wcaiPrefix);
        }
        try { return m.isAtMe(); } catch (Throwable t) { return false; }
    }
    if (wcaiWhitelistUsers != null && wcaiWhitelistUsers.length() > 0 && !wcaiCsvContains(wcaiWhitelistUsers, sender)) return false;
    String mode = wcaiTriggerMode == null ? "all" : wcaiTriggerMode;
    if ("whitelist".equals(mode)) return wcaiCsvContains(wcaiWhitelistUsers, sender);
    if ("keyword".equals(mode)) return wcaiKeyword != null && wcaiKeyword.length() > 0 && content.indexOf(wcaiKeyword) >= 0;
    if ("prefix".equals(mode)) return wcaiPrefix != null && wcaiPrefix.length() > 0 && content.startsWith(wcaiPrefix);
    return true;
}

void wcaiOnHandleMsg(Object m) {
    try {
        if (m == null) return;
        boolean isText = false;
        try { isText = m.isText(); } catch (Throwable t) { return; }
        // Phase A：非文本消息分流。图片/表情包打标并触发；语音/文件等本阶段只识别不触发（保持原过滤行为）
        boolean isImage = false;
        boolean isEmoji = false;
        String msgType = "text";
        if (!isText) {
            try { isImage = m.isImage(); } catch (Throwable t) { isImage = false; }
            try { isEmoji = m.isEmoji(); } catch (Throwable t) { isEmoji = false; }
            if (!isImage && !isEmoji) {
                try {
                    boolean isVoice = false;
                    boolean isFile = false;
                    try { isVoice = m.isVoice(); } catch (Throwable t) {}
                    try { isFile = m.isFile(); } catch (Throwable t) {}
                    if (isVoice || isFile) wcaiTrace("非文本消息不触发 voice=" + isVoice + " file=" + isFile);
                } catch (Throwable t) {}
                return;
            }
            msgType = isImage ? "image" : "emoji";
        }
        String content = null;
        if (isText) {
            try { content = m.getContent(); } catch (Throwable t) { return; }
            if (content == null) return;
            content = content.trim();
            if (content.length() == 0) return;
            if (content.length() > 2000) content = content.substring(0, 2000) + "...";
        } else {
            content = isImage ? "[图片]" : "[表情包]";
        }
        String talker = null;
        try { talker = m.getTalker(); } catch (Throwable t) { return; }
        if (talker == null || talker.length() == 0) return;
        String sender = null;
        try { sender = m.getSendTalker(); } catch (Throwable t) {}
        if (sender == null) sender = "";
        boolean isSend = false;
        try { isSend = m.isSend(); } catch (Throwable t) {}
        if (isSend) {
            // /ai 命令仍只对文本生效；自己发出的图片/表情包直接忽略
            if (isText) wcaiHandleCommand(talker, content);
            return;
        }
        if (!wcaiEnabled) return;
        if (wcaiIsMuted(talker)) return;
        boolean isGroup = false;
        try { isGroup = m.isGroupChat(); } catch (Throwable t) {}
        if (wcaiIsQuietNow()) return;
        long msgId = 0L;
        try { msgId = m.getMsgId(); } catch (Throwable t) {}
        if (wcaiSeenMsg(msgId)) return;
        if (!wcaiShouldTrigger(m, talker, sender, content, isGroup, !isText)) return;
        if (!wcaiRateAllowed(talker)) {
            log("WeChatAI 会话限频，跳过: " + talker);
            return;
        }
        long createTime = 0L;
        try { createTime = m.getCreateTime(); } catch (Throwable t) {}
        JSONObject job = new JSONObject();
        job.put("kind", "event");
        job.put("talker", talker);
        job.put("sender", sender);
        job.put("sender_name", wcaiDisplayName(sender, talker));
        job.put("content", content);
        job.put("msg_type", msgType);
        job.put("is_group", isGroup);
        job.put("is_at_me", isGroup && wcaiSafeIsAtMe(m));
        job.put("msg_id", msgId);
        job.put("create_time", createTime);
        if (wcaiTypingHint && isGroup) {
            try { insertSystemMsg(talker, "AI 正在思考…", System.currentTimeMillis()); } catch (Throwable t) {}
        }
        if (!isText) log("WeChatAI 收到" + (isImage ? "图片" : "表情包") + "消息，已入队: " + talker + " · msgId=" + msgId);
        if (wcaiQueue != null) wcaiQueue.offer(job);
    } catch (Throwable t) {
        log("WeChatAI 处理消息异常: " + t);
    }
}

boolean wcaiSafeIsAtMe(Object m) {
    try { return m.isAtMe(); } catch (Throwable t) { return false; }
}

void wcaiWorker(JSONObject job) {
    try {
        String msgType = job.optString("msg_type", "text");
        // Phase A 安全策略：不在消息链路下载图片（WA downloadImg 在 BeanShell 多线程下会阻塞/死锁），
        // 只上报 msg_type 与占位文本；media_path 留给 Phase B 的图片传输方案。
        String mediaPath = "";
        wcaiDispatchToApp(
            job.optString("talker", ""),
            job.optString("sender", ""),
            job.optString("sender_name", ""),
            job.optString("content", ""),
            job.optBoolean("is_group", false),
            job.optBoolean("is_at_me", false),
            job.optLong("msg_id", 0L),
            job.optLong("create_time", 0L),
            msgType,
            mediaPath
        );
        wcaiReplyCount++;
    } catch (Throwable t) {
        log("WeChatAI worker 异常: " + t);
    }
}