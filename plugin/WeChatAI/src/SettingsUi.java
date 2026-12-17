// WeChatAI 插件设置界面（原生 Dialog，无需额外依赖）
import java.util.*;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.widget.EditText;
import android.text.InputType;

void wcaiOpenSettings() {
    try {
        Activity activity = getTopActivity();
        if (activity == null) {
            toast("无法打开设置：没有前台界面");
            return;
        }
        String[] items = new String[]{
            "自动回复: " + (wcaiRepliesEnabled() ? "开启" : "关闭"),
            "桥接地址: " + wcaiBridgeAddress(),
            "访问令牌: " + wcaiMaskToken(wcaiBridgeToken),
            "测试连接",
            "从 App 同步配置",
            "私聊触发: " + wcaiModeName(wcaiTriggerMode),
            "群聊设置",
            "白名单 / 黑名单",
            "频率限制: " + wcaiRateLimit + " 次/分钟",
            "静默时段: " + (wcaiQuietHours == null || wcaiQuietHours.length() == 0 ? "未设置" : wcaiQuietHours),
            "回复前缀: " + (wcaiReplyPrefix == null || wcaiReplyPrefix.length() == 0 ? "无" : wcaiReplyPrefix),
            "查看状态",
            "帮助"
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("WeChatAI v" + pluginVersion);
        builder.setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    wcaiSetRepliesEnabled(!wcaiRepliesEnabled());
                    wcaiSaveConfig();
                    toast(wcaiRepliesEnabled() ? "自动回复已开启" : "自动回复已关闭");
                    wcaiOpenSettings();
                } else if (which == 1) {
                    wcaiShowTextInput(activity, "桥接地址", wcaiBridgeAddress(), false, "127.0.0.1:18765", 1);
                } else if (which == 2) {
                    wcaiShowTextInput(activity, "访问令牌", wcaiBridgeToken, true, "与 App 中一致", 2);
                } else if (which == 3) {
                    wcaiTestConnection();
                } else if (which == 4) {
                    boolean ok = wcaiSyncConfigFromApp();
                    toast(ok ? "已从 App 同步配置" : "同步失败，请检查桥接");
                    wcaiOpenSettings();
                } else if (which == 5) {
                    wcaiShowTriggerMode(activity);
                } else if (which == 6) {
                    wcaiShowGroupSettings(activity);
                } else if (which == 7) {
                    wcaiShowListsMenu(activity);
                } else if (which == 8) {
                    wcaiShowTextInput(activity, "每分钟最多回复次数", String.valueOf(wcaiRateLimit), false, "8", 8);
                } else if (which == 9) {
                    wcaiShowTextInput(activity, "静默时段", wcaiQuietHours, false, "例如 23:30-07:30，留空关闭", 9);
                } else if (which == 10) {
                    wcaiShowTextInput(activity, "回复前缀", wcaiReplyPrefix, false, "可留空", 10);
                } else if (which == 11) {
                    wcaiShowStatusDialog(activity);
                } else if (which == 12) {
                    wcaiShowHelpDialog(activity);
                }
            }
        });
        builder.setNegativeButton("关闭", null);
        builder.show();
    } catch (Throwable t) {
        log("WeChatAI 设置界面异常: " + t);
        toast("设置界面异常: " + t);
    }
}

void wcaiShowTextInput(Activity activity, String title, String current, boolean password, String hint, int kind) {
    try {
        EditText input = new EditText(activity);
        input.setText(current == null ? "" : current);
        input.setHint(hint);
        if (password) input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        else if (kind == 8) input.setInputType(InputType.TYPE_CLASS_NUMBER);
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle(title);
        builder.setView(input);
        builder.setPositiveButton("保存", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                String value = input.getText().toString().trim();
                if (kind == 1) {
                    if (!wcaiSetBridgeAddress(value)) {
                        toast("仅允许本机回环地址 (127.0.0.1 或 ::1) 且端口为 1..65535");
                        return;
                    }
                } else if (kind == 2) {
                    wcaiBridgeToken = value;
                    wcaiSaveConfig();
                } else if (kind == 8) {
                    try { wcaiRateLimit = Integer.parseInt(value); } catch (Throwable t) { wcaiRateLimit = 8; }
                    wcaiSaveConfig();
                } else if (kind == 9) {
                    wcaiQuietHours = value;
                    wcaiSaveConfig();
                } else if (kind == 10) {
                    wcaiReplyPrefix = value;
                    wcaiSaveConfig();
                }
                toast("已保存");
                wcaiOpenSettings();
            }
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    } catch (Throwable t) {
        log("WeChatAI 输入框异常: " + t);
    }
}

void wcaiShowTriggerMode(Activity activity) {
    try {
        String[] names = new String[]{"回复所有私聊消息", "仅白名单联系人", "包含关键词时回复", "以指定前缀开头"};
        String[] values = new String[]{"all", "whitelist", "keyword", "prefix"};
        int checked = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(wcaiTriggerMode)) checked = i;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("私聊触发方式");
        int[] picked = new int[]{checked};
        builder.setSingleChoiceItems(names, checked, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) { picked[0] = which; }
        });
        builder.setPositiveButton("保存", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                wcaiTriggerMode = values[picked[0]];
                wcaiSaveConfig();
                toast("触发方式已更新");
                wcaiOpenSettings();
            }
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    } catch (Throwable t) {
        log("WeChatAI 触发方式异常: " + t);
    }
}

void wcaiShowGroupSettings(Activity activity) {
    try {
        String[] items = new String[]{
            "群聊自动回复: " + (wcaiGroupEnabled ? "开启" : "关闭"),
            "群聊触发方式: " + wcaiGroupModeName(wcaiGroupTriggerMode),
            "回复时 @ 对方: " + (wcaiGroupAtReply ? "开启" : "关闭")
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("群聊设置");
        builder.setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    wcaiGroupEnabled = !wcaiGroupEnabled;
                    wcaiSaveConfig();
                    wcaiShowGroupSettings(activity);
                } else if (which == 1) {
                    wcaiShowGroupMode(activity);
                } else if (which == 2) {
                    wcaiGroupAtReply = !wcaiGroupAtReply;
                    wcaiSaveConfig();
                    wcaiShowGroupSettings(activity);
                }
            }
        });
        builder.setNegativeButton("关闭", null);
        builder.show();
    } catch (Throwable t) {}
}

void wcaiShowGroupMode(Activity activity) {
    try {
        String[] names = new String[]{"仅 @我 时回复", "回复所有群消息", "包含关键词时回复", "以指定前缀开头"};
        String[] values = new String[]{"at_me", "all", "keyword", "prefix"};
        int checked = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(wcaiGroupTriggerMode)) checked = i;
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("群聊触发方式");
        int[] picked = new int[]{checked};
        builder.setSingleChoiceItems(names, checked, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) { picked[0] = which; }
        });
        builder.setPositiveButton("保存", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                wcaiGroupTriggerMode = values[picked[0]];
                wcaiSaveConfig();
                toast("群聊触发方式已更新");
            }
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    } catch (Throwable t) {}
}

void wcaiShowListsMenu(Activity activity) {
    try {
        String[] items = new String[]{
            "私聊白名单 (" + wcaiCsvCount(wcaiWhitelistUsers) + ")",
            "私聊黑名单 (" + wcaiCsvCount(wcaiBlacklistUsers) + ")",
            "群聊白名单 (" + wcaiCsvCount(wcaiWhitelistGroups) + ")",
            "群聊黑名单 (" + wcaiCsvCount(wcaiBlacklistGroups) + ")"
        };
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("白名单 / 黑名单");
        builder.setItems(items, new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                if (which == 0) wcaiShowFriendPicker(activity, "私聊白名单", 0);
                else if (which == 1) wcaiShowFriendPicker(activity, "私聊黑名单", 1);
                else if (which == 2) wcaiShowGroupPicker(activity, "群聊白名单", 2);
                else if (which == 3) wcaiShowGroupPicker(activity, "群聊黑名单", 3);
            }
        });
        builder.setNegativeButton("关闭", null);
        builder.show();
    } catch (Throwable t) {}
}

void wcaiShowFriendPicker(Activity activity, String title, int kind) {
    try {
        List list = getFriendList();
        if (list == null || list.isEmpty()) {
            toast("没有好友数据");
            return;
        }
        String current = kind == 0 ? wcaiWhitelistUsers : wcaiBlacklistUsers;
        int n = list.size();
        String[] wxids = new String[n];
        String[] names = new String[n];
        boolean[] checked = new boolean[n];
        for (int i = 0; i < n; i++) {
            Object f = list.get(i);
            String wxid = "";
            try { wxid = f.getWxid(); } catch (Throwable t) {}
            wxids[i] = wxid;
            String name = wcaiSafeNick(wxid);
            names[i] = (name == null || name.length() == 0) ? wxid : name;
            checked[i] = wcaiCsvContains(current, wxid);
        }
        boolean[] fc = new boolean[n];
        for (int i = 0; i < n; i++) fc[i] = checked[i];
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle(title);
        builder.setMultiChoiceItems(names, checked, new DialogInterface.OnMultiChoiceClickListener() {
            public void onClick(DialogInterface dialog, int which, boolean isChecked) { fc[which] = isChecked; }
        });
        builder.setPositiveButton("保存", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < fc.length; i++) {
                    if (!fc[i]) continue;
                    if (sb.length() > 0) sb.append(",");
                    sb.append(wxids[i]);
                }
                if (kind == 0) wcaiWhitelistUsers = sb.toString();
                else wcaiBlacklistUsers = sb.toString();
                wcaiSaveConfig();
                toast("已保存 " + wcaiCsvCount(sb.toString()) + " 项");
            }
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    } catch (Throwable t) {
        toast("加载好友失败");
    }
}

void wcaiShowGroupPicker(Activity activity, String title, int kind) {
    try {
        List list = getGroupList();
        if (list == null || list.isEmpty()) {
            toast("没有群聊数据");
            return;
        }
        String current = kind == 2 ? wcaiWhitelistGroups : wcaiBlacklistGroups;
        int n = list.size();
        String[] ids = new String[n];
        String[] names = new String[n];
        boolean[] checked = new boolean[n];
        for (int i = 0; i < n; i++) {
            Object g = list.get(i);
            String id = "";
            try { id = g.getRoomId(); } catch (Throwable t) {}
            ids[i] = id;
            String name = "";
            try { name = g.getName(); } catch (Throwable t) {}
            if (name == null || name.length() == 0) {
                try { name = g.getRemark(); } catch (Throwable t) {}
            }
            names[i] = (name == null || name.length() == 0) ? id : (name + "(" + id + ")");
            checked[i] = wcaiCsvContains(current, id);
        }
        boolean[] fc = new boolean[n];
        for (int i = 0; i < n; i++) fc[i] = checked[i];
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle(title);
        builder.setMultiChoiceItems(names, checked, new DialogInterface.OnMultiChoiceClickListener() {
            public void onClick(DialogInterface dialog, int which, boolean isChecked) { fc[which] = isChecked; }
        });
        builder.setPositiveButton("保存", new DialogInterface.OnClickListener() {
            public void onClick(DialogInterface dialog, int which) {
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < fc.length; i++) {
                    if (!fc[i]) continue;
                    if (sb.length() > 0) sb.append(",");
                    sb.append(ids[i]);
                }
                if (kind == 2) wcaiWhitelistGroups = sb.toString();
                else wcaiBlacklistGroups = sb.toString();
                wcaiSaveConfig();
                toast("已保存 " + wcaiCsvCount(sb.toString()) + " 项");
            }
        });
        builder.setNegativeButton("取消", null);
        builder.show();
    } catch (Throwable t) {
        toast("加载群聊失败");
    }
}

String wcaiSafeNick(String wxid) {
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

void wcaiShowStatusDialog(Activity activity) {
    try {
        StringBuilder sb = new StringBuilder();
        sb.append("自动回复: ").append(wcaiRepliesEnabled() ? "开启" : "关闭").append("\n");
        sb.append("桥接: ").append(wcaiBridgeAddress()).append("\n");
        sb.append("令牌: ").append(wcaiMaskToken(wcaiBridgeToken)).append("\n");
        sb.append("私聊: ").append(wcaiModeName(wcaiTriggerMode)).append("\n");
        sb.append("群聊: ").append(wcaiGroupEnabled ? wcaiGroupModeName(wcaiGroupTriggerMode) : "关闭").append("\n");
        sb.append("已回复: ").append(wcaiReplyCount).append(" 次\n");
        sb.append("最近连接: ").append(wcaiLastBridgeOkAt == 0L ? "从未" : wcaiFormatTime(wcaiLastBridgeOkAt)).append("\n");
        sb.append("最近错误: ").append(wcaiHttpLastError == null || wcaiHttpLastError.length() == 0 ? "无" : wcaiHttpLastError).append("\n");
        sb.append("插件目录: ").append(pluginDir);
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("运行状态");
        builder.setMessage(sb.toString());
        builder.setPositiveButton("关闭", null);
        builder.show();
    } catch (Throwable t) {}
}

void wcaiShowHelpDialog(Activity activity) {
    try {
        String msg = "WeChatAI 由两部分组成：\n" +
            "1) 本插件（微信内收发消息）\n" +
            "2) WeChatAI App（大模型、分层记忆、人格演化）\n\n" +
            "请确保 App 后台服务运行、桥接地址与令牌一致。\n\n" +
            "命令：/ai 帮助 · /ai status · /ai on|off · /ai test · /ai sync · /ai mute|unmute";
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("帮助");
        builder.setMessage(msg);
        builder.setPositiveButton("关闭", null);
        builder.show();
    } catch (Throwable t) {}
}

String wcaiModeName(String mode) {
    if ("whitelist".equals(mode)) return "仅白名单";
    if ("keyword".equals(mode)) return "关键词";
    if ("prefix".equals(mode)) return "前缀";
    return "全部消息";
}

String wcaiGroupModeName(String mode) {
    if ("all".equals(mode)) return "全部消息";
    if ("keyword".equals(mode)) return "关键词";
    if ("prefix".equals(mode)) return "前缀";
    return "仅@我";
}
