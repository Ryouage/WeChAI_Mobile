// WeChatAI 插件与 App 的桥接协议客户端
import java.util.*;
import org.json.*;

long wcaiLastNotifyAt = 0L;
boolean wcaiWakeEnabled = true;
boolean wcaiSelfTestSend = false;
boolean wcaiTraceEnabled = false;
long wcaiLastHeartbeatAt = 0L;
String wcaiContactsSyncedOwner = "";
String wcaiContactsAttemptOwner = "";
boolean wcaiContactsLongBackoff = false;
long[] wcaiContactsRetryDelays = new long[] {1200000L, 2400000L, 3600000L};
long wcaiContactsBackoffUntil = 0L;
int wcaiContactsBackoffStep = 0;
long[] wcaiContactsBackoffDelays = new long[] {3600000L, 21600000L, 86400000L};
long wcaiLastBridgeOkAt = 0L;
Thread wcaiWakeThread = null;
HashMap wcaiGroupNameCache = new HashMap();
HashMap wcaiGroupCountCache = new HashMap();
long wcaiGroupCacheAt = 0L;
// P3-2：wcai_send_* 清理策略（脚本级变量，BeanShell 兼容）
// 保留窗口：24 小时内发出的文件一律不删（避免删掉 WA 可能仍异步引用的刚发文件）
long WCAI_SENT_MEDIA_KEEP_MS = 24L * 60L * 60L * 1000L;
// 数量上限：即使都很新，也只保留最近 20 个（每文件 ≤700KB，最多约 14MB）
int WCAI_SENT_MEDIA_MAX_FILES = 20;

JSONObject wcaiPingApp() {
    String body = wcaiHttpGet("/v1/ping");
    if (body == null) return null;
    try { return new JSONObject(body); } catch (Throwable t) { return null; }
}

void wcaiTrace(String msg) {
    if (!wcaiTraceEnabled) return;
    try {
        java.io.File f = new java.io.File(cacheDir, "wcai_trace.log");
        java.io.FileWriter w = new java.io.FileWriter(f, true);
        w.write(System.currentTimeMillis() + " " + msg + "\n");
        w.close();
    } catch (Throwable t) {}
}

void wcaiWakeApp() {
    try {
        android.content.Intent intent = new android.content.Intent("com.wechatai.app.action.WAKE");
        intent.setPackage("com.wechatai.app");
        hostContext.sendBroadcast(intent);
        log("WeChatAI 已发送唤醒广播");
    } catch (Throwable t) {
        log("WeChatAI 唤醒广播失败: " + t);
    }
}

void wcaiInterruptWakeThread() {
    try { if (wcaiWakeThread != null) wcaiWakeThread.interrupt(); } catch (Throwable t) {}
}

/** 首次探测失败可发唤醒广播，最多探测三次。 */
boolean wcaiEnsureAppAwake() {
    wcaiTrace("ensure start");
    for (int i = 0; i < 3; i++) {
        String body = wcaiHttpRequest("GET", "/v1/ping", "", 2500);
        wcaiTrace("ping " + i + " -> " + (body == null ? "null" : "ok") + " err=" + wcaiHttpLastError);
        if (body != null && body.indexOf("\"ok\":true") >= 0) {
            wcaiTrace("ensure ok");
            return true;
        }
        // 首次失败时异步发送唤醒广播（WA 宿主的 sendBroadcast 在某些状态下会卡住，
        // 因此放到独立线程并限时等待，绝不阻塞消息处理）
        if (i == 0 && wcaiWakeEnabled && hostContext != null &&
            (wcaiWakeThread == null || !wcaiWakeThread.isAlive())) {
            try {
                wcaiWakeThread = new Thread(new Runnable() {
                    public void run() {
                        try { wcaiWakeApp(); } catch (Throwable t) {}
                    }
                });
                wcaiWakeThread.setDaemon(true);
                wcaiWakeThread.start();
                wcaiWakeThread.join(1200L);
                wcaiTrace("wake dispatched (async)");
            } catch (Throwable t) {
                wcaiTrace("wake async failed");
            }
        }
        if (wcaiWorkerStop || Thread.currentThread().isInterrupted()) return false;
        try { Thread.sleep(500L + i * 500L); } catch (InterruptedException e) { return false; }
    }
    wcaiTrace("ensure fail");
    return false;
}

void wcaiSafeToast(String text) {
    try {
        boolean isMain = false;
        try {
            android.os.Looper mainLooper = android.os.Looper.getMainLooper();
            isMain = mainLooper != null && mainLooper.getThread() == Thread.currentThread();
        } catch (Throwable ignored) {}
        if (isMain) {
            toast(text);
        } else {
            log("WeChatAI 提示: " + text);
        }
    } catch (Throwable t) {
        try { log("WeChatAI 提示: " + text); } catch (Throwable ignored) {}
    }
}

boolean wcaiTestConnection() {
    return wcaiTestConnection(true);
}

boolean wcaiTestConnection(boolean allowToast) {
    JSONObject ping = wcaiPingApp();
    if (ping == null) {
        String msg = "连接失败: " + (wcaiHttpLastError == null ? "无响应" : wcaiHttpLastError);
        if (allowToast) wcaiSafeToast(msg);
        log("WeChatAI " + msg);
        return false;
    }
    String engine = ping.optString("engine", "?");
    String version = ping.optString("version", "?");
    String msg = "连接成功 · WeChatAI " + version + " · 引擎 " + engine;
    if (allowToast) wcaiSafeToast(msg);
    log("WeChatAI 连接成功, engine=" + engine);
    return true;
}

boolean wcaiSyncConfigFromApp() {
    if (!wcaiEnsureAppAwake()) {
        log("WeChatAI App 未唤醒，跳过配置同步");
        return false;
    }
    JSONObject root = null;
    String body = wcaiHttpGet("/v1/plugin/config");
    if (body != null) {
        try { root = new JSONObject(body); } catch (Throwable t) {}
    }
    if (root == null || !root.optBoolean("ok", false)) {
        log("WeChatAI 配置同步失败: " + wcaiHttpLastError);
        return false;
    }
    JSONObject cfg = root.optJSONObject("config");
    if (cfg == null) return false;
    try {
        wcaiSetRepliesEnabled(cfg.optBoolean("enabled", wcaiRepliesEnabled()));
        wcaiTriggerMode = cfg.optString("trigger_mode", wcaiTriggerMode);
        wcaiKeyword = cfg.optString("keyword", wcaiKeyword);
        wcaiPrefix = cfg.optString("prefix", wcaiPrefix);
        wcaiGroupEnabled = cfg.optBoolean("group_enabled", wcaiGroupEnabled);
        wcaiGroupTriggerMode = cfg.optString("group_trigger_mode", wcaiGroupTriggerMode);
        wcaiWhitelistUsers = wcaiJoinArray(cfg.optJSONArray("whitelist_users"), wcaiWhitelistUsers);
        wcaiBlacklistUsers = wcaiJoinArray(cfg.optJSONArray("blacklist_users"), wcaiBlacklistUsers);
        wcaiWhitelistGroups = wcaiJoinArray(cfg.optJSONArray("whitelist_groups"), wcaiWhitelistGroups);
        wcaiBlacklistGroups = wcaiJoinArray(cfg.optJSONArray("blacklist_groups"), wcaiBlacklistGroups);
        wcaiRateLimit = cfg.optInt("rate_limit_per_min", wcaiRateLimit);
        wcaiQuietHours = cfg.optString("quiet_hours", wcaiQuietHours);
        wcaiReplyPrefix = cfg.optString("reply_prefix", wcaiReplyPrefix);
        wcaiMaxParts = cfg.optInt("max_reply_parts", wcaiMaxParts);
        wcaiTypingHint = cfg.optBoolean("typing_hint", wcaiTypingHint);
        String owner = cfg.optString("owner_wxid", "");
        if (owner != null && owner.length() > 0) wcaiOwnerWxid = owner;
        wcaiLastSyncAt = System.currentTimeMillis();
        wcaiSaveConfig();
        wcaiLastBridgeOkAt = System.currentTimeMillis();
        log("WeChatAI 已从 App 同步配置");
        return true;
    } catch (Throwable t) {
        log("WeChatAI 配置解析失败: " + t.getClass().getSimpleName());
        return false;
    }
}

String wcaiJoinArray(JSONArray arr, String fallback) {
    if (arr == null) return fallback == null ? "" : fallback;
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < arr.length(); i++) {
        String v = arr.optString(i, "");
        if (v == null || v.length() == 0) continue;
        if (sb.length() > 0) sb.append(",");
        sb.append(v);
    }
    return sb.toString();
}

void wcaiSendHeartbeat() {
    try {
        wcaiEnsureAppAwake();
        JSONObject body = new JSONObject();
        String heartbeatOwner = wcaiSafeLoginWxid();
        body.put("login_wxid", heartbeatOwner);
        body.put("plugin_version", pluginVersion);
        body.put("host_ver", String.valueOf(hostVerName));
        body.put("last_event_at", wcaiLastHeartbeatAt);
        body.put("muted_count", wcaiCsvCount(wcaiMutedTalkers));
        String resp = wcaiHttpPost("/v1/heartbeat", body.toString(), 8000);
        wcaiLastHeartbeatAt = System.currentTimeMillis();
        if (resp == null) return;
        JSONObject heartbeat = new JSONObject(resp);
        if (!heartbeat.optBoolean("ok", false)) return;
        wcaiLastBridgeOkAt = System.currentTimeMillis();
        Object initialGeneration = heartbeat.opt("contacts_generation");
        if (initialGeneration != null && !(initialGeneration instanceof Integer || initialGeneration instanceof Long)) return;
        if (heartbeatOwner != null && heartbeatOwner.equals(wcaiSafeLoginWxid())) {
            wcaiSyncContactsAt(wcaiLastHeartbeatAt, initialGeneration);
        }
    } catch (Throwable t) {
        log("WeChatAI 心跳失败: " + t.getClass().getSimpleName());
    }
}

String wcaiSafeLoginWxid() {
    try {
        String v = getLoginWxid();
        return v == null ? "" : v.trim();
    } catch (Throwable t) {
        return "";
    }
}

final Object wcaiLoginLock = new Object();

long wcaiCurrentLoginGen(String login) {
    synchronized (wcaiLoginLock) {
        String clean = login == null ? "" : login.trim();
        if (!clean.equals(wcaiTrackedLogin)) {
            wcaiTrackedLogin = clean;
            long next = wcaiLoginGen.incrementAndGet();
            wcaiGroupNameCache.clear();
            wcaiGroupCountCache.clear();
            if (wcaiSeenMsgs != null) wcaiSeenMsgs.clear();
            wcaiContactsSyncedOwner = "";
            wcaiContactsAttemptOwner = "";
            wcaiResetContactsBackoff();
            return next;
        }
        if (wcaiLoginGen.get() <= 0L && clean.length() > 0) {
            return wcaiLoginGen.incrementAndGet();
        }
        return wcaiLoginGen.get();
    }
}

boolean wcaiIsSameLoginSession(String expectedOwner, long expectedGen) {
    if (expectedOwner == null || expectedOwner.length() == 0 || expectedGen <= 0L) return false;
    String current = wcaiSafeLoginWxid();
    if (!expectedOwner.equals(current)) return false;
    long gen = wcaiCurrentLoginGen(current);
    return gen == expectedGen;
}

void wcaiResetContactsBackoff() {
    wcaiContactsBackoffUntil = 0L;
    wcaiContactsBackoffStep = 0;
    wcaiContactsLongBackoff = false;
}

void wcaiContactsFailed(long now, String failure) {
    if ("stale_generation".equals(failure) || "account_changed".equals(failure) || "disabled".equals(failure)) {
        wcaiResetContactsBackoff();
        return;
    }
    boolean slow = "HTTP 404".equals(failure) || "HTTP 401".equals(failure);
    if (slow != wcaiContactsLongBackoff) wcaiContactsBackoffStep = 0;
    wcaiContactsLongBackoff = slow;
    long[] delays = slow ? wcaiContactsBackoffDelays : wcaiContactsRetryDelays;
    wcaiContactsBackoffUntil = now + delays[wcaiContactsBackoffStep];
    wcaiContactsBackoffStep = Math.min(wcaiContactsBackoffStep + 1, delays.length - 1);
}

// 沿用 worker 空闲检查，不唤醒 App，不启动新线程。
void wcaiPollManualContacts() {
    if (wcaiWorkerStop || !wcaiIsValidLoopbackHost(wcaiBridgeHost)) return;
    String login = wcaiSafeLoginWxid();
    if (login == null || login.trim().length() == 0) return;
    long gen = wcaiCurrentLoginGen(login);
    JSONObject poll = new JSONObject();
    poll.put("login_wxid", login);
    poll.put("enabled", wcaiContactsSyncEnabled && wcaiRepliesEnabled());
    String result = wcaiHttpRequest("POST", "/v1/contacts/request", poll.toString(), 1000);
    if (result == null) return;
    JSONObject reply = new JSONObject(result);
    String id = reply.optString("manual_id", "");
    Object generation = reply.opt("contacts_generation");
    if (!reply.optBoolean("ok", false) || id.length() == 0 || !(generation instanceof Integer || generation instanceof Long)) return;
    boolean ok = false;
    if (wcaiIsSameLoginSession(login, gen)) {
        ok = wcaiUploadContacts(System.currentTimeMillis(), generation, id, login);
    }
    if (!ok && !id.equals(wcaiCompletedManualId)) {
        poll.put("failed_id", id);
        wcaiHttpRequest("POST", "/v1/contacts/request", poll.toString(), 1000);
    }
}

String wcaiCompletedManualId = "";

void wcaiSyncContactsAt(long now, Object initialGeneration) {
    wcaiUploadContacts(now, initialGeneration, "", "");
}

boolean wcaiUploadContacts(long now, Object initialGeneration, String manualId, String expectedOwner) {
    boolean manual = manualId.length() > 0;
    if (!wcaiContactsSyncEnabled || !wcaiRepliesEnabled() || !wcaiIsValidLoopbackHost(wcaiBridgeHost)) return false;
    String owner = wcaiSafeLoginWxid();
    if (owner == null || owner.trim().length() == 0) return false;
    if (manual && !owner.equals(expectedOwner)) return false;
    long sessionGen = wcaiCurrentLoginGen(owner);
    if (!owner.equals(wcaiContactsAttemptOwner)) {
        wcaiResetContactsBackoff();
        wcaiContactsAttemptOwner = owner;
        wcaiContactsSyncedOwner = "";
    }
    if (!manual && now < wcaiContactsBackoffUntil) return false;
    if (!manual && owner.equals(wcaiContactsSyncedOwner) && now >= wcaiContactsSyncedAt
        && now - wcaiContactsSyncedAt < 86400000L) return true;

    long start = System.nanoTime();
    ArrayList contacts = new ArrayList();
    int batches = 0;
    int succeeded = 0;
    String failure = "";
    boolean completed = false;
    try {
        List friends = getFriendList();
        if (friends == null) {
            failure = "friend_list_unavailable";
        } else {
            for (int i = 0; i < friends.size(); i++) {
                try {
                    Object friend = friends.get(i);
                    String wxid = friend.getWxid();
                    if (wxid == null || !wcaiIsDirectoryFriend(wxid.trim(), owner)) continue;
                    wxid = wxid.trim();
                    String nickname = friend.getNickname();
                    String remark = friend.getRemark();
                    if (nickname == null || nickname.trim().length() == 0) nickname = "";
                    if (remark == null || remark.trim().length() == 0) remark = "";
                    if (nickname.length() == 0 && remark.length() == 0) {
                        String fallback = wcaiDisplayName(wxid, null);
                        if (fallback != null && fallback.trim().length() > 0 && !wxid.equals(fallback)) nickname = fallback;
                    }
                    JSONObject contact = new JSONObject();
                    contact.put("wxid", wcaiClipContactField(wxid, 128));
                    contact.put("nickname", wcaiClipContactField(nickname, 256));
                    contact.put("remark", wcaiClipContactField(remark, 256));
                    contacts.add(contact);
                } catch (Throwable t) {
                    // 单项读取失败时继续处理其余好友。
                }
            }

            int total = contacts.size();
            batches = Math.max(1, (total + 199) / 200);
            Object generation = initialGeneration;
            for (int batch = 0; batch < batches; batch++) {
                int offset = batch * 200;
                JSONArray rows = new JSONArray();
                for (int i = offset; i < Math.min(offset + 200, total); i++) rows.put(contacts.get(i));
                JSONObject body = new JSONObject();
                body.put("protocol", 1);
                body.put("login_wxid", wcaiClipContactField(owner, 128));
                body.put("plugin_version", pluginVersion);
                body.put("complete", true);
                body.put("offset", offset);
                body.put("total", total);
                body.put("contacts", rows);
                if (manual) body.put("manual_id", manualId);
                if (generation != null) body.put("sync_generation", generation);
                if (!wcaiIsSameLoginSession(owner, sessionGen)) {
                    failure = "account_changed";
                    break;
                }
                if (!wcaiContactsSyncEnabled || !wcaiRepliesEnabled() || wcaiWorkerStop) {
                    failure = "disabled";
                    break;
                }
                String response = wcaiHttpPost("/v1/contacts", body.toString(), 8000);
                if (!wcaiIsSameLoginSession(owner, sessionGen)) {
                    failure = "account_changed";
                    break;
                }
                if (wcaiHttpLastError.length() > 0) {
                    failure = "HTTP 409".equals(wcaiHttpLastError) ? "stale_generation" : wcaiHttpLastError;
                    break;
                }
                JSONObject reply = response == null ? null : new JSONObject(response);
                if (reply == null || !reply.optBoolean("ok", false)) {
                    failure = "bad_response";
                    break;
                }
                if (offset == 0) {
                    Object value = reply.opt("generation");
                    if (value instanceof Integer || value instanceof Long) generation = value;
                    else if (initialGeneration != null) {
                        failure = "bad_response";
                        break;
                    }
                }
                succeeded++;
            }
            if (failure.length() == 0 && succeeded == batches) {
                if (manual) wcaiCompletedManualId = manualId;
                putLong("wcai_contacts_synced_at", now);
                wcaiContactsSyncedAt = now;
                wcaiContactsSyncedOwner = owner;
                wcaiResetContactsBackoff();
                completed = true;
            }
        }
    } catch (Throwable t) {
        failure = t.getClass().getSimpleName();
    }
    if (failure.length() > 0) {
        wcaiContactsFailed(now, failure);
        log("WARN 联系人同步失败: " + failure);
    }
    log("联系人同步: n=" + contacts.size() + " batches=" + batches + " ok=" + succeeded
        + " cost=" + ((System.nanoTime() - start) / 1000000L));
    return completed;
}

boolean wcaiIsDirectoryFriend(String wxid, String owner) {
    return wxid.length() > 0 && !wxid.equals(owner) && !wxid.endsWith("@chatroom") && !wxid.startsWith("gh_")
        && !wcaiCsvContains("filehelper,weixin,medianote,floatbottle,fmessage,tmessage,qmessage,newsapp", wxid);
}

String wcaiClipContactField(String value, int limit) {
    if (value.length() <= limit) return value;
    int end = limit;
    if (Character.isHighSurrogate(value.charAt(limit - 1)) && Character.isLowSurrogate(value.charAt(limit))) end--;
    return value.substring(0, end);
}

String wcaiShortGroupAlias(String roomId, String wxid) {
    try {
        java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest((String.valueOf(roomId) + "\u0000" + String.valueOf(wxid)).getBytes("UTF-8"));
        StringBuilder sb = new StringBuilder("成员");
        for (int i = 0; i < 3; i++) {
            sb.append(Integer.toString((d[i] & 0xff) + 0x100, 16).substring(1));
        }
        return sb.toString();
    } catch (Throwable t) {
        return "成员";
    }
}

/** #02：群聊严格仅取公开群名片，禁止回退好友备注、私聊昵称或原始 wxid。 */
String wcaiGroupMemberDisplayName(String wxid, String roomId) {
    if (wxid == null || wxid.length() == 0) return "";
    String display = "";
    try {
        String n = getFriendDisplayName(wxid, roomId);
        if (n != null) display = n.trim();
    } catch (Throwable t) {
        display = "";
    }
    if (display.length() == 0 || display.equals(wxid)) {
        return wcaiShortGroupAlias(roomId, wxid);
    }
    // 防御宿主 getFriendDisplayName 在无群名片时偷偷回退到私人备注
    try {
        String remark = getFriendRemarkName(wxid);
        String nick = getFriendNickName(wxid);
        String r = remark == null ? "" : remark.trim();
        String nk = nick == null ? "" : nick.trim();
        if (r.length() > 0 && display.equals(r) && !r.equals(nk)) {
            return wcaiShortGroupAlias(roomId, wxid);
        }
    } catch (Throwable t) {}
    return display;
}

String wcaiDisplayName(String wxid, String talker) {
    if (wxid == null || wxid.length() == 0) return "";
    if (talker != null && talker.endsWith("@chatroom")) {
        return wcaiGroupMemberDisplayName(wxid, talker);
    }
    try {
        String n = getFriendDisplayName(wxid, talker);
        if (n != null && n.length() > 0) return n;
    } catch (Throwable t) {}
    try {
        String n = getFriendRemarkName(wxid);
        if (n != null && n.length() > 0) return n;
    } catch (Throwable t) {}
    try {
        String n = getFriendNickName(wxid);
        if (n != null && n.length() > 0) return n;
    } catch (Throwable t) {}
    return wxid;
}

String wcaiGroupName(String talker, String owner) {
    if (talker == null) return "";
    long now = System.currentTimeMillis();
    if (now - wcaiGroupCacheAt > 600000L) {
        wcaiGroupNameCache.clear();
        wcaiGroupCountCache.clear();
        wcaiGroupCacheAt = now;
    }
    String cacheKey = (owner == null ? "" : owner) + ":" + talker;
    Object cached = wcaiGroupNameCache.get(cacheKey);
    if (cached != null) return String.valueOf(cached);
    String name = "";
    try {
        List groups = getGroupList();
        if (groups != null) {
            for (int i = 0; i < groups.size(); i++) {
                Object g = groups.get(i);
                String id = null;
                try { id = g.getRoomId(); } catch (Throwable t) {}
                if (id != null && id.equals(talker)) {
                    try { name = g.getName(); } catch (Throwable t) {}
                    break;
                }
            }
        }
    } catch (Throwable t) {}
    if (name == null) name = "";
    wcaiGroupNameCache.put(cacheKey, name);
    return name;
}

int wcaiGroupCount(String talker, String owner) {
    if (talker == null) return 0;
    String cacheKey = (owner == null ? "" : owner) + ":" + talker;
    Object cached = wcaiGroupCountCache.get(cacheKey);
    if (cached != null) return Integer.parseInt(String.valueOf(cached));
    int count = 0;
    try { count = getGroupMemberCount(talker); } catch (Throwable t) {}
    wcaiGroupCountCache.put(cacheKey, String.valueOf(count));
    return count;
}

JSONArray wcaiHistoryArray(String talker, long currentMsgId, boolean isGroup, String expectedOwner, long expectedGen) {
    JSONArray arr = new JSONArray();
    try {
        if (!wcaiIsSameLoginSession(expectedOwner, expectedGen)) return arr;
        List list = queryHistoryMsg(talker, 0L, true, 24);
        if (!wcaiIsSameLoginSession(expectedOwner, expectedGen)) return arr;
        if (list == null || list.size() == 0) return arr;
        int start = Math.max(0, list.size() - 20);
        for (int i = start; i < list.size(); i++) {
            Object h = list.get(i);
            if (h == null) continue;
            long id = 0L;
            try { id = h.getMsgId(); } catch (Throwable t) {}
            if (id != 0L && id == currentMsgId) continue;
            String text = null;
            try { text = h.getContent(); } catch (Throwable t) {}
            boolean hIsText = true;
            try { hIsText = h.isText(); } catch (Throwable t) { hIsText = true; }
            if (!hIsText) {
                // 历史里的图片/表情包归一化为占位，链接卡片提取标题和链接，避免把微信原始 XML 喂给模型；语音/文件等直接跳过
                boolean hImg = false;
                boolean hEmoji = false;
                try { hImg = h.isImage(); } catch (Throwable t) {}
                try { hEmoji = h.isEmoji(); } catch (Throwable t) {}
                if (hImg) text = "[图片]";
                else if (hEmoji) text = "[表情包]";
                else {
                    boolean hLink = false;
                    boolean hApp = false;
                    try { hLink = h.isLink(); } catch (Throwable t) {}
                    try { hApp = h.isApp(); } catch (Throwable t) {}
                    if ((hLink || hApp) && !wcaiIsExcludedAppType(h)) {
                        String linkHist = wcaiExtractLinkHistory(text, hLink);
                        if (linkHist.length() > 0) text = linkHist;
                        else continue;
                    } else {
                        continue;
                    }
                }
            }
            if (text == null || text.length() == 0) continue;
            boolean self = false;
            try { self = h.isSend(); } catch (Throwable t) {}
            String hSender = "";
            try { hSender = h.getSendTalker(); } catch (Throwable t) {}
            String hName = self ? "我" : (isGroup ? wcaiGroupMemberDisplayName(hSender, talker) : wcaiDisplayName(hSender, talker));
            long ctime = 0L;
            try { ctime = h.getCreateTime(); } catch (Throwable t) {}
            JSONObject item = new JSONObject();
            item.put("sender", hSender == null ? "" : hSender);
            item.put("sender_name", hName == null ? "" : hName);
            item.put("is_self", self);
            item.put("text", text.length() > 4000 ? text.substring(0, 4000) : text);
            if (id > 0L) item.put("msg_id", id);
            item.put("create_time", ctime);
            arr.put(item);
        }
    } catch (Throwable t) {
        log("WeChatAI 读取历史失败: " + t.getClass().getSimpleName());
    }
    return arr;
}

String wcaiNewRequestId() {
    return "req-" + java.util.UUID.randomUUID().toString();
}

void wcaiLogReplyTiming(String requestId, String stage, long started, String error) {
    long elapsed = Math.max(0L, System.nanoTime() - started) / 1000000L;
    String line = "reply_timing request_id=" + requestId + " stage=" + stage + " duration_ms=" + elapsed;
    if (error.length() > 0) {
        String code = error.replace(' ', '_');
        line += " error=" + (code.matches("[A-Za-z_][A-Za-z_0-9]{0,39}") ? code : "unknown_error");
    }
    log(line);
}

String wcaiEventId(long msgId, long createTime) {
    if (msgId <= 0L) return "evt-" + java.util.UUID.randomUUID().toString();
    return "evt-" + msgId + "-" + createTime;
}

String wcaiBuildEvent(String requestId, String expectedOwner, long expectedGen,
                      String talker, String sender, String senderName, String content,
                      boolean isGroup, boolean isAtMe, long msgId, long createTime,
                      String msgType, String mediaPath,
                      String imageMd5, String imageUrl, String imageKey,
                      String imageB64, String imageMime,
                      String voiceB64, long voiceMs) {
    try {
        if (!wcaiIsSameLoginSession(expectedOwner, expectedGen)) return null;
        JSONObject root = new JSONObject();
        root.put("protocol", 1);
        root.put("event_id", wcaiEventId(msgId, createTime));
        root.put("request_id", requestId);
        root.put("plugin_version", pluginVersion);
        JSONObject host = new JSONObject();
        host.put("ver_name", String.valueOf(hostVerName));
        try { host.put("ver_code", String.valueOf(hostVerCode)); } catch (Throwable t) { host.put("ver_code", ""); }
        host.put("login_wxid", expectedOwner);
        host.put("login_generation", expectedGen);
        try { host.put("device", android.os.Build.MODEL); } catch (Throwable t) {}
        root.put("host", host);
        JSONObject message = new JSONObject();
        message.put("msg_id", msgId);
        message.put("talker", talker == null ? "" : talker);
        message.put("sender", sender == null ? "" : sender);
        message.put("sender_name", isGroup ? wcaiGroupMemberDisplayName(sender, talker) : (senderName == null ? "" : senderName));
        message.put("is_group", isGroup);
        message.put("is_at_me", isAtMe);
        message.put("text", content == null ? "" : content);
        message.put("msg_type", (msgType == null || msgType.length() == 0) ? "text" : msgType);
        // B1 可选字段：图片 md5 / CDN 地址 / AES 密钥（App 侧下载+解密；旧 App 忽略未知字段）
        if (imageMd5 != null && imageMd5.length() > 0) message.put("image_md5", imageMd5);
        if (imageUrl != null && imageUrl.length() > 0) message.put("image_url", imageUrl);
        if (imageKey != null && imageKey.length() > 0) message.put("image_key", imageKey);
        if (imageB64 != null && imageB64.length() > 0) message.put("image_b64", imageB64);
        if (imageMime != null && imageMime.length() > 0) message.put("image_mime", imageMime);
        if (mediaPath != null && mediaPath.length() > 0) message.put("media_path", mediaPath);
        // 可选 voice_b64（MP3 原始字节 ≤1,200,000）/ voice_ms（时长）。
        // 旧 App 忽略未知字段；不带时 App 按占位处理（与图片/表情包同一降级语义）。
        if (voiceB64 != null && voiceB64.length() > 0) message.put("voice_b64", voiceB64);
        if (voiceMs > 0) message.put("voice_ms", voiceMs);
        message.put("create_time", createTime);
        root.put("message", message);
        root.put("history", wcaiHistoryArray(talker, msgId, isGroup, expectedOwner, expectedGen));
        if (!wcaiIsSameLoginSession(expectedOwner, expectedGen)) return null;
        JSONObject extra = new JSONObject();
        if (isGroup) {
            extra.put("group_name", wcaiGroupName(talker, expectedOwner));
            extra.put("member_count", wcaiGroupCount(talker, expectedOwner));
        }
        root.put("extra", extra);
        if (!wcaiIsSameLoginSession(expectedOwner, expectedGen)) return null;
        return wcaiBoundEvent(root, message);
    } catch (Throwable t) {
        log("WeChatAI 组装事件失败: " + t.getClass().getSimpleName());
        return null;
    }
}

String wcaiBoundEvent(JSONObject root, JSONObject message) {
    try {
        int maxBytes = 2097152;
        String body = root.toString();
        if (body.getBytes("UTF-8").length <= maxBytes) return body;
        message.remove("voice_b64");
        body = root.toString();
        if (body.getBytes("UTF-8").length <= maxBytes) return body;
        message.remove("image_b64");
        message.remove("image_mime");
        root.put("history", new JSONArray());
        body = root.toString();
        if (body.getBytes("UTF-8").length <= maxBytes) return body;
        String content = message.optString("text", "");
        message.put("text", content.substring(0, Math.min(content.length(), 200000)));
        body = root.toString();
        if (body.getBytes("UTF-8").length <= maxBytes) return body;
    } catch (Throwable t) {}
    wcaiTrace("事件超过桥接大小上限");
    return null;
}

android.os.PowerManager.WakeLock wcaiAcquireReplyWakeLock() {
    try {
        android.os.PowerManager pm = (android.os.PowerManager) hostContext.getSystemService("power");
        if (pm == null) return null;
        android.os.PowerManager.WakeLock wl = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "WeChatAI:reply");
        wl.acquire(180000L);
        return wl;
    } catch (Throwable t) {
        log("WeChatAI 获取唤醒锁失败: " + t);
        return null;
    }
}

void wcaiReleaseReplyWakeLock(android.os.PowerManager.WakeLock wl) {
    try { if (wl != null && wl.isHeld()) wl.release(); } catch (Throwable t) {}
}

boolean wcaiCanSendReply(String talker, long replyState, String expectedOwner, long expectedGen) {
    return Thread.currentThread() == wcaiWorkerThread && !wcaiWorkerStop
        && !wcaiIsMuted(talker) && !wcaiIsQuietNow()
        && (replyState & 1L) == 0L && wcaiReplyState.get() == replyState
        && wcaiIsSameLoginSession(expectedOwner, expectedGen);
}

void wcaiDispatchToApp(String requestId, String expectedOwner, long expectedGen,
                       String talker, String sender, String senderName, String content,
                       boolean isGroup, boolean isAtMe, long msgId, long createTime,
                       String msgType, String mediaPath,
                       String imageMd5, String imageUrl, String imageKey,
                       String imageB64, String imageMime,
                       String voiceB64, long voiceMs, long replyState) {
    if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
    // 等 App 回复期间持有 PARTIAL_WAKE_LOCK，避免 ROM 在等待窗口把微信进程冻结导致回复延迟
    android.os.PowerManager.WakeLock wcaiReplyLock = wcaiAcquireReplyWakeLock();
    long dispatchStart = System.nanoTime();
    try {
        boolean awake = wcaiEnsureAppAwake();
        wcaiLogReplyTiming(requestId, "plugin_wake", dispatchStart, awake ? "" : "wake_failed");
        if (!awake) {
            wcaiNotifyErrorThrottled("WeChatAI App 未运行或被系统冻结，暂时无法回复");
            return;
        }
        if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
        long buildStart = System.nanoTime();
        String eventJson = wcaiBuildEvent(requestId, expectedOwner, expectedGen, talker, sender, senderName, content, isGroup, isAtMe, msgId, createTime, msgType, mediaPath, imageMd5, imageUrl, imageKey, imageB64, imageMime, voiceB64, voiceMs);
        wcaiLogReplyTiming(requestId, "plugin_build_event", buildStart, eventJson == null ? "build_failed" : "");
        if (eventJson == null || !wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
        long bridgeStart = System.nanoTime();
        String resp = wcaiHttpPost("/v1/event", eventJson, 180000);
        wcaiLogReplyTiming(requestId, "plugin_bridge_http", bridgeStart, resp == null ? wcaiHttpLastError : "");
        if (resp == null) {
            wcaiNotifyErrorThrottled("无法连接 WeChatAI App，请确认后台服务运行且地址正确");
            return;
        }
        wcaiLastBridgeOkAt = System.currentTimeMillis();
        wcaiTrace("event resp len=" + resp.length());
        if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
        wcaiHandleAppResponse(requestId, expectedOwner, expectedGen, talker, sender, isGroup, isAtMe, resp, replyState);
    } catch (Throwable t) {
        wcaiLogReplyTiming(requestId, "plugin_dispatch", dispatchStart, t.getClass().getSimpleName());
    } finally {
        wcaiReleaseReplyWakeLock(wcaiReplyLock);
    }
}

void wcaiHandleAppResponse(String requestId, String expectedOwner, long expectedGen, String talker, String sender, boolean isGroup, boolean isAtMe, String resp, long replyState) {
    long responseStart = System.nanoTime();
    wcaiTrace("handle resp begin");
    try {
        JSONObject root = new JSONObject(resp);
        boolean ok = root.optBoolean("ok", false);
        String action = root.optString("action", "");
        if (ok && "reply".equals(action)) {
            JSONObject reply = root.optJSONObject("reply");
            if (reply == null) return;
            List texts = new ArrayList();
            JSONArray parts = reply.optJSONArray("parts");
            if (parts != null && parts.length() > 0) {
                for (int i = 0; i < parts.length(); i++) {
                    String p = parts.optString(i, "");
                    if (p != null && p.trim().length() > 0) texts.add(p);
                }
            }
            if (texts.isEmpty()) {
                String t = reply.optString("text", "");
                if (t != null && t.trim().length() > 0) texts.add(t);
            }
            JSONArray mediaArr = reply.optJSONArray("media");
            boolean hasMedia = mediaArr != null && mediaArr.length() > 0;
            wcaiTrace("resp media n=" + (mediaArr == null ? -1 : mediaArr.length()));
            if (texts.isEmpty() && !hasMedia) return;
            long delay = reply.optLong("delay_ms", 600L);
            long waitStart = System.nanoTime();
            if (delay > 0) {
                try {
                    Thread.sleep(Math.min(delay, 6000L));
                } catch (InterruptedException e) {
                    wcaiLogReplyTiming(requestId, "plugin_send_wait", waitStart, "interrupted");
                    return;
                }
            }
            wcaiLogReplyTiming(requestId, "plugin_send_wait", waitStart, "");
            long sendStart = System.nanoTime();
            int maxParts = wcaiMaxParts <= 0 ? 1 : wcaiMaxParts;
            int sent = 0;
            wcaiTrace("reply begin parts=" + texts.size());
            for (int i = 0; i < texts.size() && i < maxParts; i++) {
                String out = String.valueOf(texts.get(i));
                if (wcaiReplyPrefix != null && wcaiReplyPrefix.length() > 0) out = wcaiReplyPrefix + out;
                if (isGroup && wcaiGroupAtReply && isAtMe && i == 0 && sender != null && sender.length() > 0) {
                    out = "[AtWx=" + sender + "] " + out;
                }
                wcaiTrace("sendText begin " + i + " chars=" + out.length());
                if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
                long partStart = System.nanoTime();
                try {
                    sendText(talker, out);
                    wcaiLogReplyTiming(requestId, "plugin_send_text", partStart, "");
                } catch (Throwable st) {
                    wcaiLogReplyTiming(requestId, "plugin_send_text", partStart, st.getClass().getSimpleName());
                }
                sent++;
                if (i < texts.size() - 1) {
                    try { Thread.sleep(400L + i * 150L); } catch (InterruptedException e) { return; }
                }
            }
            wcaiTrace("reply done sent=" + sent);
            wcaiLogReplyTiming(requestId, "plugin_send_text_total", sendStart, "");
            // Phase C3：App 随回复下发的媒体（重发最近图片/表情包）
            if (hasMedia) {
                try { Thread.sleep(300L); } catch (InterruptedException e) { return; }
                if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
                long mediaStart = System.nanoTime();
                wcaiSendAppMedia(talker, mediaArr.optJSONObject(0), replyState, expectedOwner, expectedGen);
                wcaiLogReplyTiming(requestId, "plugin_send_media", mediaStart, "");
            }
        } else if (ok && "skip".equals(action)) {
            log("WeChatAI 跳过回复");
        } else {
            String code = root.optString("code", "error");
            if (!code.matches("[a-z_]{1,40}")) code = "error";
            wcaiLogReplyTiming(requestId, "plugin_app_result", responseStart, code);
            if ("llm_not_configured".equals(code)) {
                wcaiNotifyErrorThrottled("请在 WeChatAI App 中配置大模型");
            } else if (!"rate_limited".equals(code) && !"contact_muted".equals(code)) {
                wcaiNotifyErrorThrottled("AI 回复失败: " + code);
            }
        }
    } catch (Throwable t) {
        wcaiTrace("handle resp error");
        wcaiLogReplyTiming(requestId, "plugin_app_result", responseStart, t.getClass().getSimpleName());
    }
    wcaiTrace("handle resp end");
}

/** Phase C3：把 App 随回复下发的媒体（base64）写入插件缓存目录，并调用 WA sendImage 发送 */
void wcaiSendAppMedia(String talker, JSONObject media, long replyState, String expectedOwner, long expectedGen) {
    try {
        if (media == null) { wcaiTrace("media send: media null"); return; }
        String b64 = media.optString("b64", "");
        wcaiTrace("media send begin b64Len=" + (b64 == null ? -1 : b64.length()));
        if (b64 == null || b64.length() == 0 || b64.length() > 900000) {
            log("WeChatAI 重发媒体跳过: b64 长度异常");
            return;
        }
        byte[] data = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
        wcaiTrace("media decoded len=" + (data == null ? -1 : data.length));
        if (data == null || data.length == 0 || data.length > 700000) {
            log("WeChatAI 重发媒体跳过: 字节异常");
            return;
        }
        String mime = media.optString("mime", "image/jpeg");
        String ext = "jpg";
        if (mime != null && mime.indexOf("png") >= 0) ext = "png";
        else if (mime != null && mime.indexOf("gif") >= 0) ext = "gif";
        else if (mime != null && mime.indexOf("webp") >= 0) ext = "webp";
        String md5 = media.optString("md5", "");
        // P3-1：md5 来自桥接响应（外部输入），直接拼进文件名可被 ../ 等字符影响路径；
        // 与 App 侧 MediaCache.sanitizeHint 同口径，只保留 [0-9a-zA-Z_-]，超长截断。
        String hint = wcaiSafeFileHint(md5);
        if (hint.length() == 0) hint = String.valueOf(System.currentTimeMillis());
        // P3-2：写入前先清理历史 wcai_send_*（本方法在既有 worker 线程内调用，不新增线程/定时器）。
        // 只删「足够旧」的文件，避免删掉 WA sendImage 可能仍异步引用的刚刚发出的文件。
        wcaiPruneOldSentMedia();
        String name = "wcai_send_" + hint + "." + ext;
        java.io.File f = new java.io.File(cacheDir, name);
        java.io.FileOutputStream os = new java.io.FileOutputStream(f);
        try {
            os.write(data);
        } finally {
            try { os.close(); } catch (Throwable t2) {}
        }
        wcaiTrace("media file=" + f.getAbsolutePath() + " exists=" + f.isFile() + " len=" + f.length());
        if (!f.isFile() || f.length() <= 0) {
            log("WeChatAI 重发媒体写入失败");
            return;
        }
        if (!wcaiCanSendReply(talker, replyState, expectedOwner, expectedGen)) return;
        sendImage(talker, f.getAbsolutePath());
        wcaiTrace("media sendImage ok talker=" + talker);
        log("WeChatAI 已重发媒体: " + name + " · " + f.length() + "B · kind=" + media.optString("kind", "image"));
    } catch (Throwable t) {
        wcaiTrace("media send exception: " + t.getClass().getSimpleName());
        log("WeChatAI 重发媒体失败");
    }
}

/**
 * P3-2：清理插件缓存目录里过期的 wcai_send_* 文件。
 *
 * 背景：C3 重发把待发媒体写成 cacheDir/wcai_send_<md5>.<ext>，发送后从不删除，
 * 长期使用会无量累积（每文件 ≤700KB）。
 *
 * 设计（刻意保守）：
 *  - **不做「发完立即删」**：WA sendImage 是否异步引用文件未经验证，立即删可能导致发送失败；
 *  - 改为**下次发送前清理**：只删 mtime 早于保留窗口的文件，刚发出的不可能被删；
 *  - 在既有 worker 线程内同步执行（不新增线程/定时器，符合插件红线）；
 *  - 顺带设数量上限：即使文件很新，也只保留最近 N 个，避免短时间刷屏式重发把目录撑爆；
 *  - 任何异常静默（清理失败绝不能影响本条媒体的发送）。
 */
void wcaiPruneOldSentMedia() {
    try {
        java.io.File dir = new java.io.File(cacheDir);
        java.io.File[] list = dir.listFiles();
        if (list == null || list.length == 0) return;
        long now = System.currentTimeMillis();
        java.util.ArrayList files = new java.util.ArrayList();
        for (int i = 0; i < list.length; i++) {
            java.io.File f = list[i];
            if (f == null || !f.isFile()) continue;
            String n = f.getName();
            if (n == null || !n.startsWith("wcai_send_")) continue;
            files.add(f);
        }
        int total = files.size();
        if (total == 0) return;
        // 按 mtime 从旧到新排序（简单插入排序，数量很小）
        for (int i = 1; i < files.size(); i++) {
            java.io.File cur = (java.io.File) files.get(i);
            int j = i - 1;
            while (j >= 0 && ((java.io.File) files.get(j)).lastModified() > cur.lastModified()) {
                files.set(j + 1, files.get(j));
                j--;
            }
            files.set(j + 1, cur);
        }
        int removed = 0;
        for (int i = 0; i < total; i++) {
            java.io.File f = (java.io.File) files.get(i);
            boolean tooOld = (now - f.lastModified()) > WCAI_SENT_MEDIA_KEEP_MS;
            boolean tooMany = (total - i - 1) >= WCAI_SENT_MEDIA_MAX_FILES; // 保留最新的 N 个
            if (tooOld || tooMany) {
                if (f.delete()) removed++;
            }
        }
        if (removed > 0) wcaiTrace("prune sent media removed=" + removed);
    } catch (Throwable t) {
        wcaiTrace("prune sent media EX " + t);
    }
}

/**
 * P3-1：把外部输入的字符串清洗成安全的文件名片段。
 * 只保留 [0-9a-zA-Z_-]，最多 64 字符；不允许路径分隔符 / 点号 / 空白 / 控制字符。
 * 用字符循环而非正则，规避 BeanShell 解释器的兼容问题（插件脚本禁忌）。
 */
String wcaiSafeFileHint(String raw) {
    if (raw == null) return "";
    String s = raw.trim();
    if (s.length() == 0) return "";
    if (s.length() > 64) s = s.substring(0, 64);
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < s.length(); i++) {
        char c = s.charAt(i);
        boolean ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == '-';
        if (ok) sb.append(c);
        if (sb.length() >= 64) break;
    }
    return sb.toString();
}

void wcaiNotifyErrorThrottled(String message) {
    long now = System.currentTimeMillis();
    if (now - wcaiLastNotifyAt < 600000L) return;
    wcaiLastNotifyAt = now;
    // WAuxiliary 部分版本的 notify() 缺少 smallIcon 会直接抛裸 IllegalArgumentException，
    // BeanShell try/catch 无法拦截宿主内置命令抛出的裸 RuntimeException，会导致微信主进程崩溃；
    // 后台线程也不应调用 toast()，统一写入插件日志（App 侧同时记录 WARN 日志）。
    try { log("WeChatAI 提示: " + message); } catch (Throwable t) {}
}

void wcaiSelfTestSend() {
    if (!wcaiSelfTestSend) return;
    try {
        wcaiTrace("selftest send begin");
        sendText("filehelper", "WeChatAI 自检消息 " + System.currentTimeMillis());
        wcaiTrace("selftest send ok");
        log("WeChatAI 自检消息已发送到文件传输助手");
    } catch (Throwable t) {
        wcaiTrace("selftest send error " + t);
        log("WeChatAI 自检发送失败: " + t);
    }
}
