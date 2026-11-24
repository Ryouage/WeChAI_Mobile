// WeChatAI 插件 HTTP 客户端（原生 Socket，纯文本读写，规避 BeanShell 的 byte[] 兼容问题）
import java.net.*;
import java.io.*;
import java.util.*;

int wcaiHttpLastCode = 0;
String wcaiHttpLastError = "";
String wcaiHttpLastBody = "";

String wcaiHttpGet(String path) {
    return wcaiHttpRequest("GET", path, "", 8000);
}

String wcaiHttpPost(String path, String body, int timeoutMs) {
    return wcaiHttpRequest("POST", path, body, timeoutMs);
}

String wcaiHttpRequest(String method, String path, String body, int timeoutMs) {
    wcaiTrace("http " + method + " " + path + " timeout=" + timeoutMs);
    Socket socket = null;
    String result = null;
    try {
        socket = new Socket();
        socket.connect(new InetSocketAddress(wcaiBridgeHost, wcaiBridgePort), 5000);
        socket.setSoTimeout(timeoutMs);
        String bodyText = (body == null) ? "" : body;
        String req = method + " " + path + " HTTP/1.1\r\n"
            + "Host: " + wcaiBridgeHost + ":" + wcaiBridgePort + "\r\n"
            + "Content-Type: application/json; charset=utf-8\r\n"
            + "Accept: application/json\r\n"
            + (wcaiBridgeToken != null && wcaiBridgeToken.length() > 0 ? ("X-WCAI-Token: " + wcaiBridgeToken + "\r\n") : "")
            + "Content-Length: " + bodyText.getBytes("UTF-8").length + "\r\n"
            + "Connection: close\r\n\r\n";
        OutputStream os = socket.getOutputStream();
        os.write(req.getBytes("UTF-8"));
        if (bodyText.length() > 0) os.write(bodyText.getBytes("UTF-8"));
        os.flush();
        // 逐字符读取到连接关闭，避免 BeanShell 对 byte[]/char[] 数组参数的处理问题
        InputStreamReader reader = new InputStreamReader(socket.getInputStream(), "UTF-8");
        StringBuilder sb = new StringBuilder();
        int ch = reader.read();
        while (ch >= 0) {
            sb.append((char) ch);
            if (sb.length() > 4 * 1024 * 1024) break;
            ch = reader.read();
        }
        String resp = sb.toString();
        int sep = resp.indexOf("\r\n\r\n");
        String header = (sep >= 0) ? resp.substring(0, sep) : resp;
        String text = (sep >= 0) ? resp.substring(sep + 4) : "";
        int code = wcaiParseStatusCode(header);
        wcaiHttpLastCode = code;
        wcaiHttpLastBody = text;
        wcaiTrace("http response " + path + " code=" + code + " len=" + text.length());
        if (code < 200 || code >= 300) {
            wcaiHttpLastError = "HTTP " + code + ": " + wcaiShortText(text);
            log("WeChatAI bridge HTTP " + code + " " + wcaiShortText(text));
        } else {
            wcaiHttpLastError = "";
        }
        result = text;
    } catch (Throwable t) {
        wcaiHttpLastError = String.valueOf(t);
        wcaiTrace("http exception " + path + " " + t);
        log("WeChatAI bridge exception: " + t);
        result = null;
    } finally {
        try { if (socket != null) socket.close(); } catch (Throwable t2) {}
    }
    return result;
}

int wcaiParseStatusCode(String header) {
    try {
        int sp = header.indexOf(' ');
        if (sp < 0) return 0;
        String rest = header.substring(sp + 1).trim();
        int sp2 = rest.indexOf(' ');
        String codeStr = (sp2 > 0) ? rest.substring(0, sp2) : rest;
        return Integer.parseInt(codeStr.trim());
    } catch (Throwable t) {
        return 0;
    }
}

String wcaiShortText(String s) {
    if (s == null) return "";
    if (s.length() <= 160) return s;
    return s.substring(0, 160) + "...";
}
