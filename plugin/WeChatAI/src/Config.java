// WeChatAI 插件配置模块
import java.util.*;

String wcaiBridgeHost = "127.0.0.1";
int wcaiBridgePort = 18765;
String wcaiBridgeToken = "";
// 偶数表示启用，奇数表示停用。每次切换都使先前入队的自动回复失效。
java.util.concurrent.atomic.AtomicLong wcaiReplyState = new java.util.concurrent.atomic.AtomicLong(0L);
String wcaiTriggerMode = "all";
boolean wcaiGroupEnabled = true;
String wcaiGroupTriggerMode = "at_me";
String wcaiKeyword = "";
String wcaiPrefix = "";
String wcaiWhitelistUsers = "";
String wcaiBlacklistUsers = "";
String wcaiWhitelistGroups = "";
String wcaiBlacklistGroups = "";
int wcaiRateLimit = 8;
String wcaiQuietHours = "";
String wcaiReplyPrefix = "";
boolean wcaiTypingHint = false;
int wcaiMaxParts = 2;
String wcaiOwnerWxid = "";
String wcaiTrackedLogin = "";
java.util.concurrent.atomic.AtomicLong wcaiLoginGen = new java.util.concurrent.atomic.AtomicLong(0L);
String wcaiMutedTalkers = "";
boolean wcaiSyncFromApp = true;
boolean wcaiGroupAtReply = true;
long wcaiLastSyncAt = 0L;
boolean wcaiContactsSyncEnabled = true;
long wcaiContactsSyncedAt = 0L;

boolean wcaiRepliesEnabled() {
    return (wcaiReplyState.get() & 1L) == 0L;
}

void wcaiSetRepliesEnabled(boolean enabled) {
    long state;
    do {
        state = wcaiReplyState.get();
        if (((state & 1L) == 0L) == enabled) return;
    } while (!wcaiReplyState.compareAndSet(state, state + 1L));
}

void wcaiLoadConfig() {
    wcaiBridgeHost = getString("wcai_bridge_host", "127.0.0.1");
    wcaiBridgePort = getInt("wcai_bridge_port", 18765);
    wcaiBridgeToken = getString("wcai_bridge_token", "");
    wcaiSetRepliesEnabled(getBoolean("wcai_enabled", true));
    wcaiTriggerMode = getString("wcai_trigger_mode", "all");
    wcaiGroupEnabled = getBoolean("wcai_group_enabled", true);
    wcaiGroupTriggerMode = getString("wcai_group_trigger_mode", "at_me");
    wcaiKeyword = getString("wcai_keyword", "");
    wcaiPrefix = getString("wcai_prefix", "");
    wcaiWhitelistUsers = getString("wcai_whitelist_users", "");
    wcaiBlacklistUsers = getString("wcai_blacklist_users", "");
    wcaiWhitelistGroups = getString("wcai_whitelist_groups", "");
    wcaiBlacklistGroups = getString("wcai_blacklist_groups", "");
    wcaiRateLimit = getInt("wcai_rate_limit", 8);
    wcaiQuietHours = getString("wcai_quiet_hours", "");
    wcaiReplyPrefix = getString("wcai_reply_prefix", "");
    wcaiTypingHint = getBoolean("wcai_typing_hint", false);
    wcaiMaxParts = getInt("wcai_max_parts", 2);
    wcaiOwnerWxid = getString("wcai_owner_wxid", "");
    wcaiMutedTalkers = getString("wcai_muted_talkers", "");
    wcaiSyncFromApp = getBoolean("wcai_sync_from_app", true);
    wcaiWakeEnabled = getBoolean("wcai_wake_enabled", true);
    wcaiSelfTestSend = getBoolean("wcai_selftest_send", false);
    wcaiTraceEnabled = getBoolean("wcai_trace_enabled", false);
    wcaiGroupAtReply = getBoolean("wcai_group_at_reply", true);
    wcaiLastSyncAt = getLong("wcai_last_sync_at", 0L);
    wcaiContactsSyncEnabled = getBoolean("wcai_contacts_sync_enabled", true);
    wcaiContactsSyncedAt = getLong("wcai_contacts_synced_at", 0L);
}

void wcaiSaveConfig() {
    putString("wcai_bridge_host", wcaiBridgeHost);
    putInt("wcai_bridge_port", wcaiBridgePort);
    putString("wcai_bridge_token", wcaiBridgeToken);
    putBoolean("wcai_enabled", wcaiRepliesEnabled());
    putString("wcai_trigger_mode", wcaiTriggerMode);
    putBoolean("wcai_group_enabled", wcaiGroupEnabled);
    putString("wcai_group_trigger_mode", wcaiGroupTriggerMode);
    putString("wcai_keyword", wcaiKeyword);
    putString("wcai_prefix", wcaiPrefix);
    putString("wcai_whitelist_users", wcaiWhitelistUsers);
    putString("wcai_blacklist_users", wcaiBlacklistUsers);
    putString("wcai_whitelist_groups", wcaiWhitelistGroups);
    putString("wcai_blacklist_groups", wcaiBlacklistGroups);
    putInt("wcai_rate_limit", wcaiRateLimit);
    putString("wcai_quiet_hours", wcaiQuietHours);
    putString("wcai_reply_prefix", wcaiReplyPrefix);
    putBoolean("wcai_typing_hint", wcaiTypingHint);
    putInt("wcai_max_parts", wcaiMaxParts);
    putString("wcai_owner_wxid", wcaiOwnerWxid);
    putString("wcai_muted_talkers", wcaiMutedTalkers);
    putBoolean("wcai_sync_from_app", wcaiSyncFromApp);
    putBoolean("wcai_wake_enabled", wcaiWakeEnabled);
    putBoolean("wcai_selftest_send", wcaiSelfTestSend);
    putBoolean("wcai_trace_enabled", wcaiTraceEnabled);
    putBoolean("wcai_group_at_reply", wcaiGroupAtReply);
    putLong("wcai_last_sync_at", wcaiLastSyncAt);
    putBoolean("wcai_contacts_sync_enabled", wcaiContactsSyncEnabled);
}

boolean wcaiIsValidLoopbackHost(String host) {
    return "127.0.0.1".equals(host) || "::1".equals(host);
}

boolean wcaiIsValidPort(int port) {
    return port >= 1 && port <= 65535;
}

String wcaiBridgeAddress() {
    return wcaiBridgeHost + ":" + wcaiBridgePort;
}

boolean wcaiSetBridgeAddress(String address) {
    if (address == null) return false;
    String a = address.trim();
    if (a.startsWith("http://")) a = a.substring(7);
    if (a.startsWith("https://")) return false;
    int slash = a.indexOf("/");
    if (slash >= 0) a = a.substring(0, slash);
    String newHost = "";
    int newPort = wcaiBridgePort;
    if (a.startsWith("[")) {
        int close = a.indexOf("]");
        if (close <= 1) return false;
        newHost = a.substring(1, close).trim();
        if (close + 1 < a.length()) {
            if (a.charAt(close + 1) != ':') return false;
            try { newPort = Integer.parseInt(a.substring(close + 2).trim()); } catch (Throwable t) { return false; }
        }
    } else {
        int idx = a.indexOf(":");
        if (idx > 0) {
            newHost = a.substring(0, idx).trim();
            try { newPort = Integer.parseInt(a.substring(idx + 1).trim()); } catch (Throwable t) { return false; }
        } else if (a.length() > 0) {
            newHost = a;
        }
    }
    if (!wcaiIsValidLoopbackHost(newHost) || !wcaiIsValidPort(newPort)) return false;
    wcaiBridgeHost = newHost;
    wcaiBridgePort = newPort;
    wcaiSaveConfig();
    return true;
}

boolean wcaiCsvContains(String csv, String id) {
    if (csv == null || csv.length() == 0 || id == null || id.length() == 0) return false;
    String[] parts = csv.split(",");
    for (int i = 0; i < parts.length; i++) {
        if (parts[i].trim().equals(id)) return true;
    }
    return false;
}

String wcaiCsvAdd(String csv, String id) {
    if (id == null || id.length() == 0) return csv == null ? "" : csv;
    if (wcaiCsvContains(csv, id)) return csv;
    if (csv == null || csv.length() == 0) return id;
    return csv + "," + id;
}

String wcaiCsvRemove(String csv, String id) {
    if (csv == null || csv.length() == 0) return "";
    StringBuilder sb = new StringBuilder();
    String[] parts = csv.split(",");
    for (int i = 0; i < parts.length; i++) {
        String p = parts[i].trim();
        if (p.length() == 0 || p.equals(id)) continue;
        if (sb.length() > 0) sb.append(",");
        sb.append(p);
    }
    return sb.toString();
}

int wcaiCsvCount(String csv) {
    if (csv == null || csv.length() == 0) return 0;
    return csv.split(",").length;
}

boolean wcaiIsMuted(String talker) {
    return wcaiCsvContains(wcaiMutedTalkers, talker);
}

boolean wcaiToggleMuteConversation(String talker) {
    if (wcaiIsMuted(talker)) {
        wcaiMutedTalkers = wcaiCsvRemove(wcaiMutedTalkers, talker);
        wcaiSaveConfig();
        wcaiSafeToast("本会话 AI 已恢复");
        return false;
    } else {
        wcaiMutedTalkers = wcaiCsvAdd(wcaiMutedTalkers, talker);
        wcaiSaveConfig();
        wcaiSafeToast("本会话 AI 已暂停");
        return true;
    }
}

boolean wcaiIsQuietNow() {
    String q = wcaiQuietHours;
    if (q == null) return false;
    q = q.trim();
    if (q.length() == 0) return false;
    int dash = q.indexOf("-");
    if (dash <= 0) return false;
    try {
        String[] a = q.substring(0, dash).trim().split(":");
        String[] b = q.substring(dash + 1).trim().split(":");
        int start = Integer.parseInt(a[0]) * 60 + Integer.parseInt(a[1]);
        int end = Integer.parseInt(b[0]) * 60 + Integer.parseInt(b[1]);
        Calendar cal = Calendar.getInstance();
        int now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        if (start == end) return false;
        if (start < end) return now >= start && now < end;
        return now >= start || now < end;
    } catch (Throwable t) {
        return false;
    }
}

String wcaiMaskToken(String token) {
    if (token == null || token.length() == 0) return "(未设置)";
    if (token.length() <= 8) return "****";
    return token.substring(0, 4) + "****" + token.substring(token.length() - 4);
}
