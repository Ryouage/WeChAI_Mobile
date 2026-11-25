package android.util;

/** JVM 仿真用 android.util.Base64 stub（插件读本地图片转 base64 时使用） */
public class Base64 {
    public static final int NO_WRAP = 2;

    public static String encodeToString(byte[] data, int flags) {
        if (data == null) return "";
        return java.util.Base64.getEncoder().encodeToString(data);
    }

    public static byte[] decode(String str, int flags) {
        if (str == null) return new byte[0];
        return java.util.Base64.getDecoder().decode(str);
    }
}
