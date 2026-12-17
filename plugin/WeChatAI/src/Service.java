// WeChatAI 插件运行时与服务
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

Thread wcaiWorkerThread = null;
boolean wcaiWorkerStop = false;
volatile boolean wcaiWorkerAlive = false;
LinkedBlockingQueue wcaiQueue = null;
ConcurrentHashMap wcaiRateMap = null;
HashMap wcaiSeenMsgs = null;
long wcaiSeenCleanAt = 0L;
long wcaiReplyCount = 0L;

void wcaiInitRuntime() {
    wcaiQueue = new LinkedBlockingQueue(64);
    wcaiRateMap = new ConcurrentHashMap();
    wcaiSeenMsgs = new HashMap();
    wcaiSeenCleanAt = 0L;
    wcaiWorkerStop = false;
    wcaiContactsSyncedOwner = "";
    wcaiContactsAttemptOwner = "";
    wcaiResetContactsBackoff();
}


void wcaiOnLoad() {
    wcaiLoadConfig();
    wcaiInitRuntime();
    log(pluginName + " v" + pluginVersion + " 已加载 · 构建 20261217a · 桥接 " + wcaiBridgeAddress() + " · 登录 " + wcaiSafeLoginWxid());
    if (!wcaiRepliesEnabled()) log("WeChatAI 当前为停用状态（/ai on 或在设置中开启）");
    // 所有脚本调用都集中到 worker 单线程（BeanShell 解释器锁不可重入跨线程，独立定时线程会阻塞 worker）
    wcaiWorkerThread = new Thread(new Runnable() {
        public void run() {
            wcaiWorkerLoop();
        }
    });
    try {
        wcaiWorkerThread.setUncaughtExceptionHandler(new Thread.UncaughtExceptionHandler() {
            public void uncaughtException(Thread t, Throwable e) {
                wcaiWorkerAlive = false;
                try {
                    log("WeChatAI worker 未捕获异常: " + (e == null ? "unknown" : e.getClass().getSimpleName()));
                } catch (Throwable ignored) {}
            }
        });
    } catch (Throwable t) {}
    wcaiWorkerAlive = true;
    wcaiWorkerThread.start();
    wcaiEnqueueSync();
}

void wcaiOnUnload() {
    wcaiWorkerStop = true;
    try { if (wcaiWorkerThread != null) wcaiWorkerThread.interrupt(); } catch (Throwable t) {}
    wcaiWorkerThread = null;
    if (wcaiQueue != null) wcaiQueue.clear();
    wcaiQueue = null;
    wcaiInterruptWakeThread();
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
        wcaiPollManualContacts();
        if (now - wcaiLastHeartbeatAt > 600000L) {
            wcaiSendHeartbeat();
        }
    } catch (Throwable t) {
        log("WeChatAI 定时任务异常: " + t.getClass().getSimpleName());
    }
}

void wcaiWorkerLoop() {
    wcaiWorkerAlive = true;
    LinkedBlockingQueue activeQueue = wcaiQueue;
    long lastTick = System.nanoTime();
    try {
        while (!wcaiWorkerStop && Thread.currentThread() == wcaiWorkerThread) {
            try {
                Object item = null;
                try {
                    item = activeQueue.poll(60000L, java.util.concurrent.TimeUnit.MILLISECONDS);
                } catch (InterruptedException ie) {
                    break;
                }
                if (wcaiWorkerStop || Thread.currentThread() != wcaiWorkerThread) break;
                long now = System.nanoTime();
                if (item == null || now - lastTick >= 60000000000L) {
                    lastTick = now;
                    wcaiRunPeriodicTick();
                }
                if (item == null) continue;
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
                log("WeChatAI worker 异常: " + t.getClass().getSimpleName());
            }
        }
    } finally {
        wcaiWorkerAlive = false;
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
        // Phase A：非文本消息分流。图片/表情包/语音/链接卡片按规则触发；文件等其他类型保持静默忽略
        boolean isImage = false;
        boolean isEmoji = false;
        boolean isVoiceMsg = false;
        boolean isLinkCard = false;
        String msgType = "text";
        String linkCardContent = "";
        if (!isText) {
            try { isImage = m.isImage(); } catch (Throwable t) { isImage = false; }
            try { isEmoji = m.isEmoji(); } catch (Throwable t) { isEmoji = false; }
            try { isVoiceMsg = m.isVoice(); } catch (Throwable t) { isVoiceMsg = false; }
            if (!isImage && !isEmoji && !isVoiceMsg) {
                boolean isLink = false;
                boolean isApp = false;
                try { isLink = m.isLink(); } catch (Throwable t) { isLink = false; }
                try { isApp = m.isApp(); } catch (Throwable t) { isApp = false; }
                if ((isLink || isApp) && !wcaiIsExcludedAppType(m)) {
                    String rawLink = "";
                    try { rawLink = m.getContent(); } catch (Throwable t) {}
                    linkCardContent = wcaiExtractLinkContent(rawLink, isLink);
                    if (linkCardContent.length() > 0) {
                        isLinkCard = true;
                    }
                }
                if (!isLinkCard) {
                    try {
                        boolean isFile = false;
                        try { isFile = m.isFile(); } catch (Throwable t) {}
                        if (isFile) wcaiTrace("非文本消息不触发 file=true");
                    } catch (Throwable t) {}
                    return;
                }
            }
            if (!isLinkCard) {
                msgType = isImage ? "image" : (isEmoji ? "emoji" : "voice");
            }
        }
        String content = null;
        if (isText) {
            try { content = m.getContent(); } catch (Throwable t) { return; }
            if (content == null) return;
            content = content.trim();
            if (content.length() == 0) return;
            if (content.length() > 2000) content = content.substring(0, 2000) + "...";
        } else if (isLinkCard) {
            content = linkCardContent;
        } else {
            content = isImage ? "[图片]" : (isEmoji ? "[表情包]" : "[语音]");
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
            // /ai 命令仍只对文本生效；自己发出的图片/表情包/链接卡片直接忽略
            if (isText) wcaiHandleCommand(talker, content);
            return;
        }
        long replyState = wcaiReplyState.get();
        if ((replyState & 1L) != 0L) return;
        if (wcaiIsMuted(talker)) return;
        boolean isGroup = false;
        try { isGroup = m.isGroupChat(); } catch (Throwable t) {}
        if (wcaiIsQuietNow()) return;
        long msgId = 0L;
        try { msgId = m.getMsgId(); } catch (Throwable t) {}
        if (wcaiSeenMsg(msgId)) return;
        if (!wcaiShouldTrigger(m, talker, sender, content, isGroup, (!isText && !isLinkCard))) return;
        if (!wcaiRateAllowed(talker)) {
            log("WeChatAI 会话限频，跳过: " + talker);
            return;
        }
        long createTime = 0L;
        try { createTime = m.getCreateTime(); } catch (Throwable t) {}
        // B1：图片消息只提取字符串字段（md5 / bigImgUrl→midImgUrl / key），不下载图片、不调用 WA downloadImg
        String imageMd5 = "";
        String imageUrl = "";
        String imageKey = "";
        String imageLocalPath = "";
        if (isImage) {
            try {
                Object img = m.getImageMsg();
                if (img != null) {
                    try { imageMd5 = img.getMd5(); } catch (Throwable t) {}
                    try { imageUrl = img.getBigImgUrl(); } catch (Throwable t) {}
                    String midImageUrl = null;
                    try { midImageUrl = img.getMidImgUrl(); } catch (Throwable t) {}
                    if ((imageUrl == null || imageUrl.length() == 0) && midImageUrl != null) imageUrl = midImageUrl;
                    try { imageKey = img.getKey(); } catch (Throwable t) {}
                }
            } catch (Throwable t) {
                wcaiTrace("getImageMsg failed: " + t.getClass().getSimpleName());
            }
            if (imageMd5 == null) imageMd5 = "";
            if (imageUrl == null) imageUrl = "";
            if (imageKey == null) imageKey = "";
            // 微信本地缓存路径（THUMBNAIL_DIRPATH:// 虚拟路径由 worker 解析成真实文件后读 base64）
            try { imageLocalPath = m.getImgPath(); } catch (Throwable t) {}
            if (imageLocalPath == null) imageLocalPath = "";
            // 诊断信息走 trace（默认关闭），避免污染 plugin.log
            wcaiTrace("[IMG] md5Len=" + imageMd5.length() + " urlLen=" + imageUrl.length()
                + " keyLen=" + imageKey.length() + " pathLen=" + imageLocalPath.length());
        }
        // Phase C1：表情包消息解析——从原始 XML 提取 md5 与可直接下载的 cdnurl（App 端下载后交给视觉模型）
        if (isEmoji) {
            String emojiRaw = "";
            try { emojiRaw = m.getContent(); } catch (Throwable t) {}
            if (emojiRaw == null) emojiRaw = "";
            org.w3c.dom.Element emoji = wcaiMediaElement(emojiRaw, "emoji");
            String emojiMd5 = emoji == null ? "" : emoji.getAttribute("md5");
            String emojiCdnUrl = emoji == null ? "" : wcaiNormalizeCdnUrl(emoji.getAttribute("cdnurl"));
            if (!emojiMd5.matches("[0-9a-fA-F]{32}")) emojiMd5 = "";
            if (emojiMd5.length() > 0) imageMd5 = emojiMd5;
            if (emojiCdnUrl.length() > 0) imageUrl = emojiCdnUrl;
            // 诊断日志只记录长度与 host，不打印完整 URL（含 filekey）
            wcaiTrace("[EMOJI] rawLen=" + emojiRaw.length() + " md5Len=" + imageMd5.length() + " urlLen=" + imageUrl.length());
        }
        // WA 在真实语音消息上通过 getImgPath() 提供 voice2 文件标识。
        // XML 提供时长和可选的 bufid 一致性校验。
        String voiceBufid = "";
        String voiceHostId = "";
        String voiceAccount = "";
        long voiceMs = 0L;
        if (isVoiceMsg) {
            String voiceRaw = "";
            try { voiceRaw = m.getContent(); } catch (Throwable t) {}
            if (voiceRaw == null) voiceRaw = "";
            org.w3c.dom.Element voice = wcaiMediaElement(voiceRaw, "voicemsg");
            voiceBufid = voice == null ? "" : voice.getAttribute("bufid");
            try { voiceHostId = m.getImgPath(); } catch (Throwable t) {}
            if (voiceHostId == null) voiceHostId = "";
            voiceAccount = wcaiSafeLoginWxid();
            if (voiceAccount == null) voiceAccount = "";
            String vl = voice == null ? "" : voice.getAttribute("voicelength");
            try { if (vl != null && vl.length() > 0) voiceMs = Long.parseLong(vl); } catch (Throwable t) {}
            wcaiTrace("[VOICE] rawLen=" + voiceRaw.length() + " bufidLen=" + voiceBufid.length()
                + " imgPathLen=" + voiceHostId.length() + " hostIdMissing=" + (voiceHostId.length() == 0));
        }
        String queuedOwner = wcaiSafeLoginWxid();
        if (queuedOwner == null || queuedOwner.length() == 0) {
            wcaiTrace("跳过消息：当前登录账号为空");
            return;
        }
        long queuedLoginGen = wcaiCurrentLoginGen(queuedOwner);
        String senderName = isGroup ? wcaiGroupMemberDisplayName(sender, talker) : wcaiDisplayName(sender, talker);
        JSONObject job = new JSONObject();
        job.put("kind", "event");
        job.put("login_wxid", queuedOwner);
        job.put("login_generation", queuedLoginGen);
        job.put("talker", talker);
        job.put("sender", sender);
        job.put("sender_name", senderName);
        job.put("content", content);
        job.put("msg_type", msgType);
        if (imageMd5.length() > 0) job.put("image_md5", imageMd5);
        if (imageUrl.length() > 0) job.put("image_url", imageUrl);
        if (imageKey.length() > 0) job.put("image_key", imageKey);
        if (imageLocalPath.length() > 0) job.put("image_local_path", imageLocalPath);
        if (voiceHostId.length() > 0) {
            job.put("voice_host_id", voiceHostId);
            if (voiceBufid.length() > 0) job.put("voice_bufid", voiceBufid);
        }
        if (voiceAccount.length() > 0) job.put("voice_account", voiceAccount);
        if (voiceMs > 0) job.put("voice_ms", voiceMs);
        job.put("is_group", isGroup);
        job.put("is_at_me", isGroup && wcaiSafeIsAtMe(m));
        job.put("msg_id", msgId);
        job.put("create_time", createTime);
        job.put("reply_state", replyState);
        job.put("request_id", wcaiNewRequestId());
        job.put("queued_at", System.nanoTime());
        if (wcaiQueue == null || !wcaiQueue.offer(job)) {
            wcaiLogReplyTiming(job.getString("request_id"), "plugin_queue", job.getLong("queued_at"), "queue_full");
            return;
        }
        if (wcaiTypingHint && isGroup) {
            try { insertSystemMsg(talker, "AI 正在思考…", System.currentTimeMillis()); } catch (Throwable t) {}
        }
        if (!isText) wcaiTrace("媒体事件已入队: type=" + msgType);
    } catch (Throwable t) {
        log("WeChatAI 处理消息异常: " + t.getClass().getSimpleName());
    }
}

boolean wcaiSafeIsAtMe(Object m) {
    try { return m.isAtMe(); } catch (Throwable t) { return false; }
}

void wcaiWorker(JSONObject job) {
    String requestId = job.optString("request_id", "");
    if (requestId.length() == 0) requestId = wcaiNewRequestId();
    long workerStart = System.nanoTime();
    try {
        String talker = job.optString("talker", "");
        long replyState = job.optLong("reply_state", -1L);
        String expectedOwner = job.optString("login_wxid", "");
        long expectedGen = job.optLong("login_generation", 0L);
        if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
        long queuedAt = job.optLong("queued_at", 0L);
        if (queuedAt != 0L && System.nanoTime() - queuedAt >= 60000000000L) {
            wcaiLogReplyTiming(requestId, "plugin_queue", queuedAt, "queue_timeout");
            return;
        }
        if (queuedAt != 0L) wcaiLogReplyTiming(requestId, "plugin_queue", queuedAt, "");
        String msgType = job.optString("msg_type", "text");
        // B1：插件只上报图片字符串字段（md5/url/key），由 App 下载 + 解密；
        // 仍不在消息链路下载图片（WA downloadImg 在 BeanShell 多线程下会阻塞/死锁）。
        String mediaPath = "";
        // B1 图片通道：从微信进程内读取已解密的本地缩略图 JPEG（不联网、不调用 downloadImg），
        // 压缩成 base64 随事件上报，由 App 写入私有缓存并生成 media_path。
        String imageB64 = "";
        String imageMime = "";
        if ("image".equals(msgType)) {
            if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
            String localPath = job.optString("image_local_path", "");
            String imageMd5 = job.optString("image_md5", "");
            String resolved = wcaiResolveImageFile(localPath, imageMd5);
            if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
            if (resolved.length() > 0) {
                String encoded = wcaiReadImageBase64(resolved);
                if (encoded.length() > 0) {
                    imageB64 = encoded;
                    imageMime = "image/jpeg";
                    wcaiTrace("图片本地命中: b64Len=" + encoded.length());
                } else {
                    wcaiTrace("图片读取/base64 失败");
                }
            } else {
                wcaiTrace("图片本地文件未找到");
            }
        }
        // 语音 ASR（2026-11-29）：worker 内读 voice2 SILK → silkToMp3 → base64（同 B1 模式：文件字节仅在微信进程内处理）
        String voiceB64 = "";
        long voiceMs = job.optLong("voice_ms", 0L);
        String voiceAccount = job.optString("voice_account", "");
        String voiceHostId = job.optString("voice_host_id", "");
        if ("voice".equals(msgType) && voiceHostId.length() == 0) {
            wcaiTrace("[VOICE] worker 跳过：宿主标识缺失");
        } else if ("voice".equals(msgType) && job.optLong("msg_id", 0L) > 0L
            && expectedOwner.equals(voiceAccount) && wcaiIsSameLoginSession(expectedOwner, expectedGen)) {
            String silkPath = wcaiResolveVoiceFile(job.optString("voice_bufid", ""), voiceHostId);
            if (silkPath.length() > 0) {
                voiceB64 = wcaiConvertVoiceToMp3Base64(silkPath);
                if (!wcaiIsSameLoginSession(expectedOwner, expectedGen)) {
                    voiceB64 = "";
                    log("WeChatAI 语音转码期间账号已切换（终止旧任务）");
                    return;
                } else if (voiceB64.length() > 0) {
                    log("WeChatAI 语音文件精确匹配并转码: b64Len=" + voiceB64.length());
                } else {
                    log("WeChatAI 语音转码失败（回落占位）");
                }
            }
        }
        wcaiLogReplyTiming(requestId, "plugin_prepare", workerStart, "");
        wcaiDispatchToApp(
            requestId,
            expectedOwner,
            expectedGen,
            talker,
            job.optString("sender", ""),
            job.optString("sender_name", ""),
            job.optString("content", ""),
            job.optBoolean("is_group", false),
            job.optBoolean("is_at_me", false),
            job.optLong("msg_id", 0L),
            job.optLong("create_time", 0L),
            msgType,
            mediaPath,
            job.optString("image_md5", ""),
            job.optString("image_url", ""),
            job.optString("image_key", ""),
            imageB64,
            imageMime,
            voiceB64,
            voiceMs,
            replyState
        );
        wcaiReplyCount++;
    } catch (Throwable t) {
        wcaiLogReplyTiming(requestId, "plugin_worker", workerStart, t.getClass().getSimpleName());
    }
}

// ===== 多用户（应用分身）支持：微信数据根目录按宿主 userId 动态解析 =====
/**
 * 返回宿主微信的 MicroMsg 根目录（找不到返回空串）。
 * 背景：分身/多开（如 ColorOS MultiApp 的 user 999）下微信数据在
 * /data/user/999/com.tencent.mm/MicroMsg，而 /data/data/com.tencent.mm 指向 user 0
 * 且对分身进程是 Permission denied —— 因此路径不能硬编码。
 * 顺序：① 宿主 Context 私有目录反推（最可靠，天然跟随当前 userId）
 *       ② 无 Context 的 JVM harness 可注入目录（wcai.mock.micromsg.dir）
 */
String wcaiMicroMsgRoot() {
    try {
        if (hostContext != null) {
            java.io.File files = hostContext.getFilesDir();
            if (files == null || files.getParentFile() == null) return "";
            java.io.File dataDir = files.getParentFile().getCanonicalFile();
            java.io.File mm = new java.io.File(dataDir, "MicroMsg");
            return mm.isDirectory() && mm.equals(mm.getCanonicalFile()) ? mm.getAbsolutePath() : "";
        }
        // 仅供无 Android Context 的 JVM 仿真注入。
        String fixture = System.getProperty("wcai.mock.micromsg.dir", "");
        if (fixture.length() > 0) {
            java.io.File mm = new java.io.File(fixture);
            if (mm.isDirectory()) return mm.getCanonicalPath();
        }
    } catch (Throwable t) {
        wcaiTrace("MicroMsg 根目录不可用");
    }
    return "";
}

boolean wcaiInsideRoot(java.io.File root, java.io.File file) {
    try {
        return file.getCanonicalPath().startsWith(root.getCanonicalPath() + java.io.File.separator);
    } catch (Throwable t) {
        return false;
    }
}

// ===== B1 图片本地缓存读取（微信进程内文件，不联网、不调用 downloadImg） =====
/** 把 getImgPath() 的虚拟路径/直接路径解析为真实图片文件（找不到返回空串，带短重试） */
String wcaiResolveImageFile(String localPath, String md5) {
    try {
        int attempts = (localPath != null && localPath.length() > 0) ? 6 : 1;
        for (int i = 0; i < attempts; i++) {
            String p = wcaiResolveImageFileOnce(localPath);
            if (p.length() > 0) return p;
            // 兜底：按 md5 找原图（wxgf 原图会被魔数校验拒绝，仅普通 JPEG 原图可用）
            if (md5 != null && md5.length() == 32) {
                String p2 = wcaiResolveOriginalByMd5(md5);
                if (p2.length() > 0) return p2;
            }
            if (i < attempts - 1) Thread.sleep(250L);
        }
    } catch (Throwable t) {}
    return "";
}

String wcaiResolveOriginalByMd5(String md5) {
    if (md5 == null || !md5.matches("[0-9a-fA-F]{32}")) return "";
    String hash = md5.toLowerCase(java.util.Locale.ROOT);
    return wcaiFindImage2(hash, hash + ".jpg");
}

String wcaiFindImage2(String hash, String name) {
    try {
        String root = wcaiMicroMsgRoot();
        if (root.length() == 0) return "";
        java.io.File mm = new java.io.File(root);
        java.io.File[] dirs = mm.listFiles();
        if (dirs == null) return "";
        String relative = "image2/" + hash.substring(0, 2) + "/" + hash.substring(2, 4) + "/" + name;
        java.io.File match = null;
        for (int i = 0; i < dirs.length; i++) {
            java.io.File file = new java.io.File(dirs[i], relative);
            if (!file.isFile() || file.length() == 0 || !file.equals(file.getCanonicalFile())) continue;
            if (match != null) return "";
            match = file;
        }
        if (match != null && wcaiInsideRoot(mm, match)) return match.getAbsolutePath();
    } catch (Throwable t) {}
    return "";
}

// ===== 语音 ASR（2026-11-29）：voice2 SILK 定位 + silkToMp3 转码（探针已验证可用） =====
/** md5 hex 小写（BeanShell 无现成实现；供 voice2 目录推导用） */
String wcaiMd5Hex(String src) {
    try {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
        byte[] d = md.digest(src.getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < d.length; i++) {
            sb.append(Integer.toString((d[i] & 0xff) + 0x100, 16).substring(1));
        }
        return sb.toString();
    } catch (Throwable t) {
        return "";
    }
}

/** 用当前微信进程打开的消息数据库绑定账号目录。多库或无法读取时回落占位。 */
java.io.File wcaiVoiceAccountRoot(java.io.File mm) {
    java.io.File[] descriptors = new java.io.File("/proc/self/fd").listFiles();
    if (descriptors == null) return null;
    java.io.File active = null;
    for (int i = 0; i < descriptors.length; i++) {
        try {
            String target = android.system.Os.readlink(descriptors[i].getAbsolutePath());
            if (!target.endsWith("/EnMicroMsg.db")) continue;
            java.io.File db = new java.io.File(target).getCanonicalFile();
            java.io.File account = db.getParentFile();
            if (account == null || !mm.equals(account.getParentFile()) || !db.isFile()) continue;
            if (active != null && !active.equals(account)) return null;
            active = account;
        } catch (Throwable t) {}
    }
    return active;
}

boolean wcaiSameVoiceAccount(String queuedAccount) {
    return queuedAccount.length() > 0 && queuedAccount.equals(wcaiSafeLoginWxid());
}

/** 精确推导的文件需在整个宿主用户内唯一，且属于当前打开的微信账号。 */
String wcaiResolveVoiceFile(String bufid, String hostId) {
    if (hostId == null || hostId.length() == 0) return "";
    try {
        String id = hostId.endsWith(".amr") ? hostId.substring(0, hostId.length() - 4) : hostId;
        if (id.startsWith("msg_")) id = id.substring(4);
        if (bufid.length() > 0 && !id.equals(bufid)) return "";
        if (!id.matches("[A-Za-z0-9_-]{4,128}")) return "";
        String h = wcaiMd5Hex(id);
        if (h.length() < 4) return "";
        String root = wcaiMicroMsgRoot();
        if (root.length() == 0) return "";
        java.io.File mm = new java.io.File(root).getCanonicalFile();
        java.io.File account = wcaiVoiceAccountRoot(mm);
        if (account == null) return "";
        java.io.File[] dirs = mm.listFiles();
        if (dirs == null) return "";
        String relative = "voice2/" + h.substring(0, 2) + "/" + h.substring(2, 4) + "/msg_" + id + ".amr";
        java.io.File match = null;
        for (int i = 0; i < dirs.length; i++) {
            java.io.File f = new java.io.File(dirs[i], relative);
            if (!f.isFile() || !f.equals(f.getCanonicalFile())) continue;
            if (match != null) return "";
            match = f;
        }
        java.io.File expected = new java.io.File(account, relative);
        if (expected.equals(match) && match.length() > 0) return match.getAbsolutePath();
    } catch (Throwable t) {
        wcaiTrace("语音文件定位失败");
    }
    return "";
}

/** SILK → MP3（WA 宿主 API）→ base64；任一步失败返回空串（回落占位）。临时 mp3 用后即删。 */
String wcaiConvertVoiceToMp3Base64(String silkPath) {
    java.io.File mp3 = null;
    java.io.FileInputStream in = null;
    String encoded = "";
    try {
        java.io.File sf = new java.io.File(silkPath);
        if (sf.isFile() && sf.length() > 0 && sf.length() <= 2000000L) {
            mp3 = new java.io.File(cacheDir, "wcai_voice_" + java.util.UUID.randomUUID() + ".mp3");
            int code = silkToMp3(silkPath, mp3.getAbsolutePath());
            if (code == 0 && mp3.isFile() && mp3.length() > 0 && mp3.length() <= 1200000L) {
                in = new java.io.FileInputStream(mp3);
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n = 0;
                while ((n = in.read(buf)) > 0) {
                    if (out.size() + n > 1200000) break;
                    out.write(buf, 0, n);
                }
                if (n < 0 && out.size() > 0) {
                    encoded = android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP);
                }
            } else {
                wcaiTrace("语音转码产物不可用: status=" + code);
            }
        }
    } catch (Throwable t) {
        wcaiTrace("语音转码失败");
    } finally {
        try { if (in != null) in.close(); } catch (Throwable t) {}
        try { if (mp3 != null) mp3.delete(); } catch (Throwable t) {}
    }
    return encoded;
}

String wcaiResolveImageFileOnce(String localPath) {
    try {
        if (localPath == null || localPath.length() == 0 || localPath.length() > 512) return "";
        String prefix = "THUMBNAIL_DIRPATH://th_";
        if (localPath.startsWith(prefix)) {
            String hash = localPath.substring(prefix.length());
            if (!hash.matches("[0-9a-fA-F]{4,128}")) return "";
            return wcaiFindImage2(hash, "th_" + hash);
        }
        String root = wcaiMicroMsgRoot();
        if (root.length() == 0) return "";
        java.io.File file = new java.io.File(localPath);
        if (file.isAbsolute() && file.isFile() && file.length() > 0 && wcaiInsideRoot(new java.io.File(root), file)) {
            return file.getCanonicalPath();
        }
    } catch (Throwable t) {}
    return "";
}

/** 读取本地图片转 base64（仅 JPEG/PNG/GIF，上限 900KB；失败返回空串） */
String wcaiReadImageBase64(String path) {
    try {
        java.io.File f = new java.io.File(path);
        long len = f.length();
        if (len <= 0L || len > 900000L) return "";
        java.io.FileInputStream in = new java.io.FileInputStream(f);
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        boolean complete = false;
        try {
            int n = in.read(buf);
            while (n > 0) {
                if (bos.size() + n > 900000) break;
                bos.write(buf, 0, n);
                n = in.read(buf);
            }
            complete = n < 0;
        } finally {
            try { in.close(); } catch (Throwable t2) {}
        }
        if (!complete || bos.size() < len) return "";
        byte[] data = bos.toByteArray();
        if (data == null || data.length < 4) return "";
        int b0 = data[0] & 0xFF;
        int b1 = data[1] & 0xFF;
        int b2 = data[2] & 0xFF;
        int b3 = data[3] & 0xFF;
        boolean jpeg = (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF);
        boolean png = (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47);
        boolean gif = (b0 == 0x47 && b1 == 0x49 && b2 == 0x46);
        if (!jpeg && !png && !gif) return "";
        return android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP);
    } catch (Throwable t) {
        wcaiTrace("图片文件读取失败");
    }
    return "";
}

// ===== Phase C：表情包消息解析（探针/后续功能） =====
/** 只读取期望元素的属性，禁用带声明的 XML 输入（包括 DTD）。 */
org.w3c.dom.Element wcaiMediaElement(String xml, String tag) {
    try {
        if (xml == null || xml.length() == 0 || xml.length() > 16384 || xml.indexOf("<!") >= 0) return null;
        javax.xml.parsers.DocumentBuilder builder = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder();
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
        org.xml.sax.InputSource source = new org.xml.sax.InputSource(new java.io.StringReader(xml));
        org.w3c.dom.Element root = builder.parse(source).getDocumentElement();
        if (tag.equals(root.getTagName())) return root;
        if (!"msg".equals(root.getTagName())) return null;
        org.w3c.dom.NodeList nodes = root.getElementsByTagName(tag);
        if (nodes.getLength() != 1 || nodes.item(0).getParentNode() != root) return null;
        return (org.w3c.dom.Element) nodes.item(0);
    } catch (Throwable t) {
        return null;
    }
}

// ===== Phase C1：表情包 cdnurl 清洗 =====
/** 清洗微信 XML 里的 cdnurl：*#* 还原为 ":"、&amp; 还原为 "&"，只接受 http/https 且长度受限 */
String wcaiNormalizeCdnUrl(String u) {
    try {
        if (u == null) return "";
        String s = u.trim();
        if (s.length() == 0) return "";
        s = s.replace("*#*", ":");
        s = s.replace("&amp;", "&");
        if (s.length() < 12 || s.length() > 4000) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) return "";
        return s;
    } catch (Throwable t) {}
    return "";
}

// ===== 链接卡片解析（isLink / web-link isApp） =====
boolean wcaiIsExcludedAppType(Object m) {
    if (m == null) return true;
    try { if (m.isFile()) return true; } catch (Throwable t) {}
    try { if (m.isQuote()) return true; } catch (Throwable t) {}
    try { if (m.isTransfer()) return true; } catch (Throwable t) {}
    try { if (m.isRedBag()) return true; } catch (Throwable t) {}
    try { if (m.isVideoNumberVideo()) return true; } catch (Throwable t) {}
    try { if (m.isNote()) return true; } catch (Throwable t) {}
    try { if (m.isShareCard()) return true; } catch (Throwable t) {}
    try { if (m.isLocation()) return true; } catch (Throwable t) {}
    return false;
}

String wcaiNormalizeWebUrl(String u) {
    try {
        if (u == null) return "";
        String s = u.trim();
        if (s.length() == 0) return "";
        s = s.replace("&amp;", "&");
        if (s.length() < 12 || s.length() > 2000) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) return "";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\r' || c == '\n' || c == '\t') return "";
        }
        return s;
    } catch (Throwable t) {}
    return "";
}

String wcaiCleanLinkText(String s, int maxLen) {
    if (s == null) return "";
    String t = s.replace('\r', ' ').replace('\n', ' ').trim();
    if (t.length() > maxLen) t = t.substring(0, maxLen) + "...";
    return t;
}

boolean wcaiHasXmlDeclarationPrefix(String xml) {
    int n = xml.length();
    for (int i = 0; i < n - 1; i++) {
        if (xml.charAt(i) == '<' && xml.charAt(i + 1) == '!') {
            if (xml.regionMatches(true, i, "<!DOCTYPE", 0, 9) || xml.regionMatches(true, i, "<!ENTITY", 0, 8)) {
                return true;
            }
        }
    }
    return false;
}

int wcaiFindXmlStart(String rawXml) {
    int idxMsg = wcaiIndexOfTagStart(rawXml, "<msg");
    int idxApp = wcaiIndexOfTagStart(rawXml, "<appmsg");
    if (idxMsg >= 0 && (idxApp < 0 || idxMsg < idxApp)) return idxMsg;
    return idxApp;
}

int wcaiIndexOfTagStart(String s, String tagPrefix) {
    int len = s.length();
    int tlen = tagPrefix.length();
    for (int i = 0; i <= len - tlen; i++) {
        if (s.charAt(i) == '<' && s.regionMatches(true, i, tagPrefix, 0, tlen)) {
            if (i + tlen == len) return i;
            char after = s.charAt(i + tlen);
            if (after == '>' || after == ' ' || after == '\t' || after == '\r' || after == '\n' || after == '/') {
                return i;
            }
        }
    }
    return -1;
}

/** 仅在 CDATA 之外对微信偶发的裸 & 做实体转义，供严格 XML 解析重试。 */
String wcaiEscapeBareAmpersands(String xml) {
    StringBuilder sb = new StringBuilder(xml.length() + 16);
    int n = xml.length();
    int i = 0;
    while (i < n) {
        if (xml.startsWith("<![CDATA[", i)) {
            int end = xml.indexOf("]]>", i + 9);
            if (end < 0) return null;
            sb.append(xml, i, end + 3);
            i = end + 3;
            continue;
        }
        char c = xml.charAt(i);
        if (c == '&') {
            int semi = xml.indexOf(';', i + 1);
            boolean entity = false;
            if (semi > i + 1 && semi - i <= 10) {
                String ent = xml.substring(i + 1, semi);
                if (ent.equals("amp") || ent.equals("lt") || ent.equals("gt") || ent.equals("quot") || ent.equals("apos")
                    || ent.startsWith("#")) {
                    entity = true;
                }
            }
            sb.append(entity ? "&" : "&amp;");
            i++;
        } else {
            sb.append(c);
            i++;
        }
    }
    return sb.toString();
}

int wcaiDomMaxDepth(org.w3c.dom.Node node, int depth, int limit) {
    if (depth > limit) return depth;
    int max = depth;
    org.w3c.dom.NodeList children = node.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
        org.w3c.dom.Node child = children.item(i);
        if (child.getNodeType() == org.w3c.dom.Node.ELEMENT_NODE) {
            int d = wcaiDomMaxDepth(child, depth + 1, limit);
            if (d > max) max = d;
            if (max > limit) return max;
        }
    }
    return max;
}

org.w3c.dom.Element wcaiFindAppMsgElement(org.w3c.dom.Element root) {
    if (root == null) return null;
    if ("appmsg".equals(root.getTagName())) return root;
    if (!"msg".equals(root.getTagName())) return null;
    org.w3c.dom.NodeList children = root.getChildNodes();
    for (int i = 0; i < children.getLength(); i++) {
        org.w3c.dom.Node n = children.item(i);
        if (n.getNodeType() == org.w3c.dom.Node.ELEMENT_NODE && "appmsg".equals(n.getNodeName())) {
            return (org.w3c.dom.Element) n;
        }
    }
    return null;
}

org.w3c.dom.Element wcaiParseLinkDom(String xmlSlice) {
    try {
        javax.xml.parsers.DocumentBuilderFactory dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        try { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Throwable t) {}
        try { dbf.setFeature("http://xml.org/sax/features/external-general-entities", false); } catch (Throwable t) {}
        try { dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false); } catch (Throwable t) {}
        try { dbf.setExpandEntityReferences(false); } catch (Throwable t) {}
        try { dbf.setXIncludeAware(false); } catch (Throwable t) {}
        javax.xml.parsers.DocumentBuilder builder = dbf.newDocumentBuilder();
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
        org.xml.sax.InputSource src = new org.xml.sax.InputSource(new java.io.StringReader(xmlSlice));
        org.w3c.dom.Element root = builder.parse(src).getDocumentElement();
        if (root == null || wcaiDomMaxDepth(root, 1, 32) > 32) return null;
        return wcaiFindAppMsgElement(root);
    } catch (Throwable t) {
        return null;
    }
}

String[] wcaiParseLinkFields(String rawXml, boolean allowEmptyType) {
    try {
        if (rawXml == null || rawXml.length() == 0 || rawXml.length() > 131072) return null;
        if (wcaiHasXmlDeclarationPrefix(rawXml)) return null;
        int start = wcaiFindXmlStart(rawXml);
        if (start < 0) return null;
        String xmlSlice = rawXml.substring(start).trim();
        if (xmlSlice.length() == 0) return null;

        org.w3c.dom.Element appmsg = wcaiParseLinkDom(xmlSlice);
        if (appmsg == null) {
            String escaped = wcaiEscapeBareAmpersands(xmlSlice);
            if (escaped != null && !escaped.equals(xmlSlice)) {
                appmsg = wcaiParseLinkDom(escaped);
            }
        }
        if (appmsg == null) return null;

        String typeVal = "";
        String title = "";
        String des = "";
        String url = "";
        String lowUrl = "";
        org.w3c.dom.NodeList children = appmsg.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            org.w3c.dom.Node n = children.item(i);
            if (n.getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) continue;
            String name = n.getNodeName();
            String val = n.getTextContent();
            if (val == null) val = "";
            if ("type".equals(name) && typeVal.length() == 0) typeVal = val.trim();
            else if ("title".equals(name) && title.length() == 0) title = val.trim();
            else if ("des".equals(name) && des.length() == 0) des = val.trim();
            else if ("url".equals(name) && url.length() == 0) url = val.trim();
            else if ("lowurl".equals(name) && lowUrl.length() == 0) lowUrl = val.trim();
        }
        if (allowEmptyType) {
            if ("6".equals(typeVal) || "19".equals(typeVal) || "33".equals(typeVal) || "36".equals(typeVal)
                || "51".equals(typeVal) || "57".equals(typeVal) || "2000".equals(typeVal) || "2001".equals(typeVal)) {
                return null;
            }
        } else {
            if (!"5".equals(typeVal) && !"4".equals(typeVal) && !"3".equals(typeVal) && !"76".equals(typeVal)) {
                return null;
            }
        }
        String normUrl = wcaiNormalizeWebUrl(url);
        if (normUrl.length() == 0) normUrl = wcaiNormalizeWebUrl(lowUrl);
        if (normUrl.length() == 0) return null;
        String cleanTitle = wcaiCleanLinkText(title, 200);
        String cleanDes = wcaiCleanLinkText(des, 300);
        if (cleanDes.equals(cleanTitle)) cleanDes = "";
        return new String[] { cleanTitle, cleanDes, normUrl };
    } catch (Throwable t) {}
    return null;
}

String wcaiExtractLinkContent(String rawXml, boolean allowEmptyType) {
    String[] fields = wcaiParseLinkFields(rawXml, allowEmptyType);
    if (fields == null) return "";
    String title = fields[0];
    String des = fields[1];
    String url = fields[2];
    StringBuilder sb = new StringBuilder("[链接]");
    if (title.length() > 0) sb.append(" 标题：").append(title);
    if (des.length() > 0) sb.append("\n摘要：").append(des);
    sb.append("\n链接：").append(url);
    return sb.toString();
}

String wcaiExtractLinkHistory(String rawXml, boolean allowEmptyType) {
    String[] fields = wcaiParseLinkFields(rawXml, allowEmptyType);
    if (fields == null) return "";
    String title = fields[0];
    String url = fields[2];
    return title.length() > 0 ? ("[链接] " + title + " " + url) : ("[链接] " + url);
}
