package android.content;

/** 最小广播请求桩，供插件唤醒线程的 JVM 测试使用。 */
public class Intent {
    public Intent(String action) {}

    public Intent setPackage(String packageName) {
        return this;
    }
}
