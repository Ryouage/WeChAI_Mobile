package harness;

public class MockFriend {
    public final String wxid;
    public final String name;
    public MockFriend(String wxid, String name) {
        this.wxid = wxid;
        this.name = name;
    }
    public String getWxid() { return wxid; }
}
