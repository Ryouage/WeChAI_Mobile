package android.util;

/** JVM 仿真用 android.util.Base64 stub（插件读本地图片转 base64 / 解码下发媒体时使用） */
public class Base64 {
    public static final int DEFAULT = 0;
    public static final int NO_PADDING = 1;
    public static final int NO_WRAP = 2;
    public static final int URL_SAFE = 8;
    public static final int CRLF = 4;

    public static String encodeToString(byte[] data, int flags) {
        if (data == null) return "";
        return java.util.Base64.getEncoder().encodeToString(data);
    }

    public static byte[] decode(String str, int flags) {
        if (str == null) return new byte[0];
        return java.util.Base64.getDecoder().decode(str);
    }

    public static byte[] decode(byte[] input, int flags) {
        if (input == null) return new byte[0];
        return java.util.Base64.getDecoder().decode(input);
    }
}
