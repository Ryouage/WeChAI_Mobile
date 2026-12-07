package harness;

public class MockFriend {
    public final String wxid;
    public final String name;
    public final String remark;

    public MockFriend(String wxid, String name) {
        this(wxid, name, "");
    }

    public MockFriend(String wxid, String name, String remark) {
        this.wxid = wxid;
        this.name = name;
        this.remark = remark;
    }

    public String getWxid() { return wxid; }
    public String getNickname() { return name; }
    public String getRemark() { return remark; }
}
