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
    log(pluginName + " v" + pluginVersion + " 已加载 · 构建 20261205-voice-owner · 桥接 " + wcaiBridgeAddress() + " · 登录 " + wcaiSafeLoginWxid());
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
        boolean isVoiceMsg = false;
        String msgType = "text";
        if (!isText) {
            try { isImage = m.isImage(); } catch (Throwable t) { isImage = false; }
            try { isEmoji = m.isEmoji(); } catch (Throwable t) { isEmoji = false; }
            try { isVoiceMsg = m.isVoice(); } catch (Throwable t) { isVoiceMsg = false; }
            if (!isImage && !isEmoji && !isVoiceMsg) {
                try {
                    boolean isFile = false;
                    try { isFile = m.isFile(); } catch (Throwable t) {}
                    if (isFile) wcaiTrace("非文本消息不触发 file=true");
                } catch (Throwable t) {}
                return;
            }
            msgType = isImage ? "image" : (isEmoji ? "emoji" : "voice");
        }
        String content = null;
        if (isText) {
            try { content = m.getContent(); } catch (Throwable t) { return; }
            if (content == null) return;
            content = content.trim();
            if (content.length() == 0) return;
            if (content.length() > 2000) content = content.substring(0, 2000) + "...";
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
                wcaiTrace("getImageMsg failed: " + t);
            }
            if (imageMd5 == null) imageMd5 = "";
            if (imageUrl == null) imageUrl = "";
            if (imageKey == null) imageKey = "";
            // 微信本地缓存路径（THUMBNAIL_DIRPATH:// 虚拟路径由 worker 解析成真实文件后读 base64）
            try { imageLocalPath = m.getImgPath(); } catch (Throwable t) {}
            if (imageLocalPath == null) imageLocalPath = "";
            // 诊断信息走 trace（默认关闭），避免污染 plugin.log
            wcaiTrace("[IMG] md5=" + imageMd5 + " urlLen=" + imageUrl.length()
                + " keyLen=" + imageKey.length() + " imgPath=" + imageLocalPath);
        }
        // Phase C1：表情包消息解析——从原始 XML 提取 md5 与可直接下载的 cdnurl（App 端下载后交给视觉模型）
        if (isEmoji) {
            String emojiRaw = "";
            try { emojiRaw = m.getContent(); } catch (Throwable t) {}
            if (emojiRaw == null) emojiRaw = "";
            String emojiMd5 = wcaiExtractXmlAttr(emojiRaw, "md5");
            String emojiCdnUrl = wcaiNormalizeCdnUrl(wcaiExtractXmlAttr(emojiRaw, "cdnurl"));
            if (emojiMd5.length() > 0) imageMd5 = emojiMd5;
            if (emojiCdnUrl.length() > 0) imageUrl = emojiCdnUrl;
            // 诊断日志只记录长度与 host，不打印完整 URL（含 filekey）
            log("[EMOJI] rawLen=" + emojiRaw.length() + " md5=" + imageMd5
                + " urlLen=" + imageUrl.length() + " urlHost=" + wcaiUrlHost(imageUrl));
        }
        // WA 在真实语音消息上通过 getImgPath() 提供 voice2 文件标识。
        // 兼容同时提供 bufid 和时长的 XML 宿主，文件归属由 worker 核对。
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
                + " imgPathLen=" + voiceHostId.length());
        }
        JSONObject job = new JSONObject();
        job.put("kind", "event");
        job.put("talker", talker);
        job.put("sender", sender);
        job.put("sender_name", wcaiDisplayName(sender, talker));
        job.put("content", content);
        job.put("msg_type", msgType);
        if (imageMd5.length() > 0) job.put("image_md5", imageMd5);
        if (imageUrl.length() > 0) job.put("image_url", imageUrl);
        if (imageKey.length() > 0) job.put("image_key", imageKey);
        if (imageLocalPath.length() > 0) job.put("image_local_path", imageLocalPath);
        if (voiceBufid.length() > 0) job.put("voice_bufid", voiceBufid);
        if (voiceHostId.length() > 0) job.put("voice_host_id", voiceHostId);
        if (voiceAccount.length() > 0) job.put("voice_account", voiceAccount);
        if (voiceMs > 0) job.put("voice_ms", voiceMs);
        job.put("is_group", isGroup);
        job.put("is_at_me", isGroup && wcaiSafeIsAtMe(m));
        job.put("msg_id", msgId);
        job.put("create_time", createTime);
        if (wcaiTypingHint && isGroup) {
            try { insertSystemMsg(talker, "AI 正在思考…", System.currentTimeMillis()); } catch (Throwable t) {}
        }
        if (!isText) log("WeChatAI 收到" + (isImage ? "图片" : (isEmoji ? "表情包" : "语音")) + "消息，已入队: " + talker + " · msgId=" + msgId);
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
        // B1：插件只上报图片字符串字段（md5/url/key），由 App 下载 + 解密；
        // 仍不在消息链路下载图片（WA downloadImg 在 BeanShell 多线程下会阻塞/死锁）。
        String mediaPath = "";
        // B1 图片通道：从微信进程内读取已解密的本地缩略图 JPEG（不联网、不调用 downloadImg），
        // 压缩成 base64 随事件上报，由 App 写入私有缓存并生成 media_path。
        String imageB64 = "";
        String imageMime = "";
        if ("image".equals(msgType)) {
            String localPath = job.optString("image_local_path", "");
            String imageMd5 = job.optString("image_md5", "");
            String resolved = wcaiResolveImageFile(localPath, imageMd5);
            if (resolved.length() > 0) {
                String encoded = wcaiReadImageBase64(resolved);
                if (encoded.length() > 0) {
                    imageB64 = encoded;
                    imageMime = "image/jpeg";
                    log("WeChatAI 图片本地命中: " + resolved + " · b64Len=" + encoded.length());
                } else {
                    wcaiTrace("图片读取/base64 失败: " + resolved);
                }
            } else {
                wcaiTrace("图片本地文件未找到: imgPath=" + localPath + " md5=" + imageMd5);
            }
        }
        // 语音 ASR（2026-11-29）：worker 内读 voice2 SILK → silkToMp3 → base64（同 B1 模式：文件字节仅在微信进程内处理）
        String voiceB64 = "";
        long voiceMs = job.optLong("voice_ms", 0L);
        String voiceAccount = job.optString("voice_account", "");
        if ("voice".equals(msgType) && job.optLong("msg_id", 0L) > 0L
            && wcaiSameVoiceAccount(voiceAccount)) {
            String silkPath = wcaiResolveVoiceFile(job.optString("voice_bufid", ""),
                job.optString("voice_host_id", ""));
            if (silkPath.length() > 0) {
                voiceB64 = wcaiConvertVoiceToMp3Base64(silkPath);
                if (!wcaiSameVoiceAccount(voiceAccount)) {
                    voiceB64 = "";
                    log("WeChatAI 语音转码期间账号已切换（回落占位）");
                } else if (voiceB64.length() > 0) {
                    log("WeChatAI 语音文件精确匹配并转码: b64Len=" + voiceB64.length());
                } else {
                    log("WeChatAI 语音转码失败（回落占位）");
                }
            }
        }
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
            mediaPath,
            job.optString("image_md5", ""),
            job.optString("image_url", ""),
            job.optString("image_key", ""),
            imageB64,
            imageMime,
            voiceB64,
            voiceMs
        );
        wcaiReplyCount++;
    } catch (Throwable t) {
        log("WeChatAI worker 异常: " + t);
    }
}

// ===== 多用户（应用分身）支持：微信数据根目录按宿主 userId 动态解析 =====
/**
 * 返回宿主微信的 MicroMsg 根目录（找不到返回空串）。
 * 背景：分身/多开（如 ColorOS MultiApp 的 user 999）下微信数据在
 * /data/user/999/com.tencent.mm/MicroMsg，而 /data/data/com.tencent.mm 指向 user 0
 * 且对分身进程是 Permission denied —— 因此路径不能硬编码。
 * 顺序：① 宿主 Context 私有目录反推（最可靠，天然跟随当前 userId）
 *       ② harness 注入目录（wcai.mock.micromsg.dir）
 *       ③ 常见候选探测（无 Context 时的兜底）
 */
String wcaiMicroMsgRoot() {
    return wcaiMicroMsgRoot(true);
}

String wcaiMicroMsgRoot(boolean probeCandidates) {
    // 1) /data/user/<userId>/com.tencent.mm/files → 父目录 → MicroMsg
    try {
        if (hostContext != null) {
            java.io.File files = hostContext.getFilesDir();
            if (files != null) {
                java.io.File dataDir = files.getParentFile();
                if (dataDir != null) {
                    java.io.File mm = new java.io.File(probeCandidates ? dataDir : dataDir.getCanonicalFile(), "MicroMsg");
                    if (mm.isDirectory() && (probeCandidates || mm.equals(mm.getCanonicalFile()))) return mm.getAbsolutePath();
                }
            }
        }
    } catch (Throwable t) {
        wcaiTrace("microMsgRoot context failed: " + t);
    }
    if (!probeCandidates && hostContext != null) return "";
    // 2/3) 注入目录 + 候选探测（不写死 userId）
    try {
        String[] cands = new String[] {
            System.getProperty("wcai.mock.micromsg.dir", ""),
            probeCandidates ? "/data/data/com.tencent.mm/MicroMsg" : "",
            probeCandidates ? "/data/user/0/com.tencent.mm/MicroMsg" : "",
            probeCandidates ? "/data/user/999/com.tencent.mm/MicroMsg" : ""
        };
        for (int i = 0; i < cands.length; i++) {
            if (cands[i] == null || cands[i].length() == 0) continue;
            java.io.File mm = new java.io.File(cands[i]);
            if (mm.isDirectory()) return mm.getAbsolutePath();
        }
    } catch (Throwable t) {}
    return "";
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
    try {
        String root = wcaiMicroMsgRoot();
        if (root.length() == 0) return "";
        java.io.File mm = new java.io.File(root);
        java.io.File[] dirs = mm.listFiles();
        if (dirs == null) return "";
        for (int i = 0; i < dirs.length; i++) {
            java.io.File image2 = new java.io.File(dirs[i], "image2");
            if (!image2.isDirectory()) continue;
            java.io.File d1 = new java.io.File(image2, md5.substring(0, 2));
            java.io.File d2 = new java.io.File(d1, md5.substring(2, 4));
            java.io.File f = new java.io.File(d2, md5 + ".jpg");
            if (f.isFile() && f.length() > 0) return f.getAbsolutePath();
        }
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
    try {
        String id = bufid;
        if (hostId.length() > 0) {
            id = hostId.endsWith(".amr") ? hostId.substring(0, hostId.length() - 4) : hostId;
            if (id.startsWith("msg_")) id = id.substring(4);
            if (bufid.length() > 0 && !id.equals(bufid)) return "";
        }
        if (!id.matches("[A-Za-z0-9_-]{4,128}")) return "";
        String h = wcaiMd5Hex(id);
        if (h.length() < 4) return "";
        String root = wcaiMicroMsgRoot(false);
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
    try {
        java.io.File sf = new java.io.File(silkPath);
        if (!sf.isFile() || sf.length() == 0 || sf.length() > 2000000L) return "";
        String mp3Path = cacheDir + "/wcai_voice_" + System.currentTimeMillis() + ".mp3";
        int code = -1;
        try { code = silkToMp3(silkPath, mp3Path); } catch (Throwable t) {
            log("WeChatAI silkToMp3 异常: " + t);
            return "";
        }
        if (code != 0) { wcaiTrace("silkToMp3 code=" + code); return ""; }
        java.io.File mf = new java.io.File(mp3Path);
        if (!mf.isFile() || mf.length() == 0) return "";
        java.io.FileInputStream fis = new java.io.FileInputStream(mf);
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n = 0;
        while ((n = fis.read(buf)) > 0) baos.write(buf, 0, n);
        fis.close();
        try { mf.delete(); } catch (Throwable t2) {}
        byte[] mp3Bytes = baos.toByteArray();
        if (mp3Bytes.length > 1500000L) return ""; // 上限 1.5MB，防超长语音撑爆事件
        return android.util.Base64.encodeToString(mp3Bytes, android.util.Base64.NO_WRAP);
    } catch (Throwable t) {
        log("WeChatAI 语音转码异常: " + t);
        return "";
    }
}

String wcaiResolveImageFileOnce(String localPath) {
    try {
        if (localPath == null || localPath.length() == 0) return "";
        // 1) 直接绝对路径（设备为 / 开头；JVM 仿真为盘符路径）
        boolean absolute = localPath.charAt(0) == '/' || (localPath.length() > 2 && localPath.charAt(1) == ':');
        if (absolute) {
            java.io.File f = new java.io.File(localPath);
            if (f.isFile() && f.length() > 0) return f.getAbsolutePath();
        }
        // 2) THUMBNAIL_DIRPATH://th_<hash> / 3) <md5>.jpg 原图
        String name = "";
        String hash = "";
        String md5File = "";
        if (localPath.startsWith("THUMBNAIL_DIRPATH://")) {
            name = localPath.substring("THUMBNAIL_DIRPATH://".length());
            hash = name.startsWith("th_") ? name.substring(3) : name;
        } else {
            return "";
        }
        String root = wcaiMicroMsgRoot();
        if (root.length() == 0) return "";
        java.io.File mm = new java.io.File(root);
        java.io.File[] dirs = mm.listFiles();
        if (dirs != null) {
            for (int i = 0; i < dirs.length; i++) {
                java.io.File image2 = new java.io.File(dirs[i], "image2");
                if (!image2.isDirectory()) continue;
                if (hash.length() >= 4) {
                    java.io.File d1 = new java.io.File(image2, hash.substring(0, 2));
                    java.io.File d2 = new java.io.File(d1, hash.substring(2, 4));
                    java.io.File f = new java.io.File(d2, name);
                    if (f.isFile() && f.length() > 0) return f.getAbsolutePath();
                }
            }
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
        try {
            int n = in.read(buf);
            while (n > 0) {
                bos.write(buf, 0, n);
                n = in.read(buf);
            }
        } finally {
            try { in.close(); } catch (Throwable t2) {}
        }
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
        wcaiTrace("read image base64 failed: " + t);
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

/** 从 XML 字符串里取属性值（容忍 name = "value" 中 '=' 两侧的空格；简单扫描，不依赖正则） */
String wcaiExtractXmlAttr(String xml, String name) {
    try {
        if (xml == null || xml.length() == 0 || name == null || name.length() == 0) return "";
        int from = 0;
        while (true) {
            int i = xml.indexOf(name, from);
            if (i < 0) return "";
            from = i + name.length();
            boolean boundary = (i == 0);
            if (!boundary) {
                char prev = xml.charAt(i - 1);
                boundary = (prev == ' ' || prev == '\t' || prev == '<' || prev == '\n' || prev == '\r');
            }
            if (!boundary) continue;
            int p = i + name.length();
            while (p < xml.length() && (xml.charAt(p) == ' ' || xml.charAt(p) == '\t')) p++;
            if (p >= xml.length() || xml.charAt(p) != '=') continue;
            p++;
            while (p < xml.length() && (xml.charAt(p) == ' ' || xml.charAt(p) == '\t')) p++;
            if (p >= xml.length() || xml.charAt(p) != '"') continue;
            int start = p + 1;
            int end = xml.indexOf('"', start);
            if (end < 0) return "";
            return xml.substring(start, end);
        }
    } catch (Throwable t) {}
    return "";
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

/** 取 URL 的 host（仅用于日志，最多 80 字符） */
String wcaiUrlHost(String u) {
    try {
        if (u == null) return "";
        int i = u.indexOf("://");
        if (i < 0) return "";
        int start = i + 3;
        int end = u.indexOf('/', start);
        if (end < 0) end = u.indexOf('?', start);
        if (end < 0) end = u.length();
        String host = u.substring(start, end);
        if (host.length() > 80) host = host.substring(0, 80);
        return host;
    } catch (Throwable t) {}
    return "";
}