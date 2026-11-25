// build 20261125h (B1 final: local WeChat thumb JPEG -> image_b64; no downloadImg; no probe log)
// WeChatAI - WAuxiliary 插件入口
// 只保留模块加载与宿主回调；业务逻辑在 src/ 下的模块中。

loadJava("src/Http.java");
loadJava("src/Config.java");
loadJava("src/Bridge.java");
loadJava("src/Service.java");
loadJava("src/Commands.java");
loadJava("src/SettingsUi.java");

void onLoad() {
    wcaiOnLoad();
}

void onUnload() {
    wcaiOnUnload();
}

void onHandleMsg(Object msgInfoBean) {
    wcaiOnHandleMsg(msgInfoBean);
}

void openSettings() {
    wcaiOpenSettings();
}

boolean onClickSendBtn(String text) {
    return false;
}

void onCreateConversationItemMenu(Object conversationBean) {
    try {
        final String talker = conversationBean.getUsername();
        addConversationItemMenuItem("WeChatAI 会话开关", new java.util.function.Consumer() {
            public void accept(Object conversation) {
                wcaiToggleMuteConversation(talker);
            }
        });
    } catch (Throwable t) {
        log("WeChatAI menu error: " + t);
    }
}

void onCreateHomePopMenu() {
    try {
        addHomePopMenuItem("WeChatAI 设置", "info", new Runnable() {
            public void run() {
                wcaiOpenSettings();
            }
        });
    } catch (Throwable t) {
        log("WeChatAI home menu error: " + t);
    }
}