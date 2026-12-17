// WeChatAI 插件命令
void wcaiHandleCommand(String talker, String content) {
    try {
        String cmd = content == null ? "" : content.trim();
        if (!cmd.startsWith("/ai")) return;
        String arg = cmd.substring(3).trim();
        if (arg.length() == 0 || arg.equals("help")) {
            wcaiSendHelp(talker);
            return;
        }
        if (arg.equals("status")) {
            wcaiSendStatus(talker);
            return;
        }
        if (arg.equals("on")) {
            wcaiSetRepliesEnabled(true);
            wcaiSaveConfig();
            sendText(talker, "WeChatAI 自动回复已开启");
            return;
        }
        if (arg.equals("off")) {
            wcaiSetRepliesEnabled(false);
            wcaiSaveConfig();
            sendText(talker, "WeChatAI 自动回复已关闭");
            return;
        }
        if (arg.equals("test")) {
            boolean ok = wcaiTestConnection(false);
            String msg = ok ? "连接成功 · " + wcaiBridgeAddress() : ("连接失败: " + (wcaiHttpLastError == null ? "无响应" : wcaiHttpLastError));
            sendText(talker, msg);
            return;
        }
        if (arg.equals("sync")) {
            boolean ok = wcaiSyncConfigFromApp();
            sendText(talker, ok ? "已从 App 同步配置" : ("同步失败: " + (wcaiHttpLastError == null ? "无响应" : wcaiHttpLastError)));
            return;
        }
        if (arg.equals("mute")) {
            wcaiMutedTalkers = wcaiCsvAdd(wcaiMutedTalkers, talker);
            wcaiSaveConfig();
            sendText(talker, "当前会话 AI 已暂停（/ai unmute 恢复）");
            return;
        }
        if (arg.equals("unmute")) {
            wcaiMutedTalkers = wcaiCsvRemove(wcaiMutedTalkers, talker);
            wcaiSaveConfig();
            sendText(talker, "当前会话 AI 已恢复");
            return;
        }
        if (arg.equals("clear")) {
            wcaiSeenMsgs.clear();
            sendText(talker, "插件本地去重缓存已清理");
            return;
        }
        if (arg.startsWith("bind ")) {
            boolean bound = wcaiSetBridgeAddress(arg.substring(5).trim());
            sendText(talker, bound
                ? ("桥接地址已设置为 " + wcaiBridgeAddress())
                : "拒绝设置：桥接地址仅允许本机回环 (127.0.0.1 或 ::1) 且端口须为 1..65535");
            return;
        }
        if (arg.startsWith("token ")) {
            wcaiBridgeToken = arg.substring(6).trim();
            wcaiSaveConfig();
            sendText(talker, "访问令牌已更新");
            return;
        }
        sendText(talker, "未知命令，发送 /ai 查看帮助");
    } catch (Throwable t) {
        log("WeChatAI 命令异常: " + t);
    }
}

void wcaiSendHelp(String talker) {
    StringBuilder sb = new StringBuilder();
    sb.append("WeChatAI 命令：\n");
    sb.append("/ai 帮助\n");
    sb.append("/ai status 运行状态\n");
    sb.append("/ai on | /ai off 开关自动回复\n");
    sb.append("/ai test 测试与 App 的连接\n");
    sb.append("/ai sync 从 App 同步触发规则\n");
    sb.append("/ai mute | /ai unmute 暂停/恢复当前会话\n");
    sb.append("/ai bind 127.0.0.1:18765 设置桥接地址\n");
    sb.append("/ai token <令牌> 设置访问令牌\n");
    sb.append("/ai clear 清理本地缓存");
    sendText(talker, sb.toString());
}

void wcaiSendStatus(String talker) {
    StringBuilder sb = new StringBuilder();
    sb.append("WeChatAI 状态\n");
    sb.append("自动回复: ").append(wcaiRepliesEnabled() ? "开启" : "关闭").append("\n");
    sb.append("桥接: ").append(wcaiBridgeAddress()).append("\n");
    sb.append("令牌: ").append(wcaiMaskToken(wcaiBridgeToken)).append("\n");
    sb.append("私聊触发: ").append(wcaiTriggerMode).append("\n");
    sb.append("群聊: ").append(wcaiGroupEnabled ? wcaiGroupTriggerMode : "关闭").append("\n");
    sb.append("静默时段: ").append(wcaiQuietHours == null || wcaiQuietHours.length() == 0 ? "未设置" : wcaiQuietHours).append("\n");
    sb.append("限频: ").append(wcaiRateLimit).append("/分钟\n");
    sb.append("本会话暂停: ").append(wcaiIsMuted(talker) ? "是" : "否").append("\n");
    sb.append("已回复: ").append(wcaiReplyCount).append(" 次\n");
    sb.append("工作线程: ").append(wcaiWorkerAlive ? "运行中" : "已停止").append("\n");
    sb.append("最近连接: ").append(wcaiLastBridgeOkAt == 0L ? "从未" : wcaiFormatTime(wcaiLastBridgeOkAt)).append("\n");
    if (wcaiHttpLastError != null && wcaiHttpLastError.length() > 0) {
        sb.append("最近错误: ").append(wcaiHttpLastError);
    }
    sendText(talker, sb.toString());
}

String wcaiFormatTime(long ts) {
    try {
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.CHINA);
        return fmt.format(new java.util.Date(ts));
    } catch (Throwable t) {
        return String.valueOf(ts);
    }
}
