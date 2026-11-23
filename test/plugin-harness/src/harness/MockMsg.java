package harness;

public class MockMsg {
    public final long msgId;
    public final String talker;
    public final String sendTalker;
    public final boolean send;
    public final String content;
    public final long createTime;
    public boolean atMe = false;
    public boolean groupChat = false;

    public MockMsg(long msgId, String talker, String sendTalker, boolean send, String content, long createTime) {
        this.msgId = msgId;
        this.talker = talker;
        this.sendTalker = sendTalker;
        this.send = send;
        this.content = content;
        this.createTime = createTime;
    }

    public long getMsgId() { return msgId; }
    public String getTalker() { return talker; }
    public String getSendTalker() { return sendTalker; }
    public boolean isSend() { return send; }
    public String getContent() { return content; }
    public long getCreateTime() { return createTime; }
    public boolean isAtMe() { return atMe; }
    public boolean isGroupChat() { return groupChat; }
    public boolean isText() { return true; }
}
