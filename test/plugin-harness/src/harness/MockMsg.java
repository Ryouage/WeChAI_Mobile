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
    /** text | image | emoji | voice | file */
    public String msgType = "text";
    public String md5 = "mock_md5_001";
    public String bigImgUrl = "https://example.invalid/big.jpg";
    public String midImgUrl = "https://example.invalid/mid.jpg";
    public String imgKey = "mock_img_key";
    public boolean imageMsgNull = false;
    /** 模拟微信本地图片缓存路径（getImgPath），默认 null */
    public String imgPath = null;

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

    public boolean isText() { return "text".equals(msgType); }
    public boolean isImage() { return "image".equals(msgType); }
    public boolean isEmoji() { return "emoji".equals(msgType); }
    public boolean isVoice() { return "voice".equals(msgType); }
    public boolean isFile() { return "file".equals(msgType); }
    public boolean isLink() { return "link".equals(msgType); }
    public boolean isApp() { return "app".equals(msgType); }
    public boolean isQuote() { return "quote".equals(msgType); }
    public boolean isTransfer() { return "transfer".equals(msgType); }
    public boolean isRedBag() { return "redbag".equals(msgType); }
    public boolean isVideoNumberVideo() { return "videonumber".equals(msgType); }
    public boolean isNote() { return "note".equals(msgType); }
    public boolean isShareCard() { return "sharecard".equals(msgType); }
    public boolean isLocation() { return "location".equals(msgType); }

    /** 模拟 WA 的 MsgInfoBean.ImageMsg 子结构 */
    public Object getImageMsg() {
        if (!"image".equals(msgType)) return null;
        if (imageMsgNull) return null;
        return new ImageMsg(md5, bigImgUrl, midImgUrl, imgKey);
    }

    /** 模拟微信本地已解密图片路径（非官方文档字段，用于 B1 探针/预案验证） */
    public String getImgPath() { return imgPath; }

    public static class ImageMsg {
        public final String md5;
        public final String bigImgUrl;
        public final String midImgUrl;
        public final String key;

        public ImageMsg(String md5, String bigImgUrl, String midImgUrl, String key) {
            this.md5 = md5;
            this.bigImgUrl = bigImgUrl;
            this.midImgUrl = midImgUrl;
            this.key = key;
        }

        public String getMd5() { return md5; }
        public String getBigImgUrl() { return bigImgUrl; }
        public String getMidImgUrl() { return midImgUrl; }
        public String getKey() { return key; }
    }
}
