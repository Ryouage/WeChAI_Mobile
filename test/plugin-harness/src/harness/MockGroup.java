package harness;

public class MockGroup {
    public final String roomId;
    public final String name;
    public final String remark;
    public MockGroup(String roomId, String name) {
        this(roomId, name, name);
    }
    public MockGroup(String roomId, String name, String remark) {
        this.roomId = roomId;
        this.name = name;
        this.remark = remark;
    }
    public String getRoomId() { return roomId; }
    public String getName() { return name; }
    public String getRemark() { return remark; }
}
