package harness;

public class MockGroup {
    public final String roomId;
    public final String name;
    public MockGroup(String roomId, String name) {
        this.roomId = roomId;
        this.name = name;
    }
    public String getRoomId() { return roomId; }
    public String getName() { return name; }
    public String getRemark() { return name; }
}
