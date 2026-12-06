// WeChatAI 插件 HTTP 客户端（原生 Socket，纯文本读写，规避 BeanShell 的 byte[] 兼容问题）
import java.net.*;
import java.io.*;
import java.util.*;

String wcaiHttpLastError = "";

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
    wcaiHttpLastError = "";
    String bodyText = (body == null) ? "" : body;
    byte[] bodyBytes = bodyText.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    if (bodyBytes.length > 2097152) {
        wcaiHttpLastError = "payload_too_large";
        return null;
    }
    try {
        socket = new Socket();
        socket.connect(new InetSocketAddress(wcaiBridgeHost, wcaiBridgePort), 5000);
        String req = method + " " + path + " HTTP/1.1\r\n"
            + "Host: " + wcaiBridgeHost + ":" + wcaiBridgePort + "\r\n"
            + "Content-Type: application/json; charset=utf-8\r\n"
            + "Accept: application/json\r\n"
            + (wcaiBridgeToken != null && wcaiBridgeToken.length() > 0 ? ("X-WCAI-Token: " + wcaiBridgeToken + "\r\n") : "")
            + "Content-Length: " + bodyBytes.length + "\r\n"
            + "Connection: close\r\n\r\n";
        OutputStream os = socket.getOutputStream();
        os.write(req.getBytes("UTF-8"));
        if (bodyBytes.length > 0) os.write(bodyBytes);
        os.flush();
        long deadline = System.nanoTime() + ((long) timeoutMs) * 1000000L;
        // 分块读取字节后一次性按 UTF-8 解码（仅用局部 byte[]，不作脚本方法参数）：
        // 不能用逐字符解释执行——响带媒体 base64 时会极慢甚至卡住 worker。
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        byte[] readBuf = new byte[16384];
        int totalRead = 0;
        InputStream input = socket.getInputStream();
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0L) throw new SocketTimeoutException();
            socket.setSoTimeout((int) Math.max(1L, remaining / 1000000L));
            int n = input.read(readBuf);
            if (deadline - System.nanoTime() <= 0L) throw new SocketTimeoutException();
            if (n < 0) break;
            if (n == 0) continue;
            if (totalRead + n > 4 * 1024 * 1024) throw new IOException("response_too_large");
            baos.write(readBuf, 0, n);
            totalRead += n;
        }
        String resp = new String(baos.toByteArray(), "UTF-8");
        wcaiTrace("http resp bytes=" + totalRead);
        int sep = resp.indexOf("\r\n\r\n");
        String header = (sep >= 0) ? resp.substring(0, sep) : resp;
        String text = (sep >= 0) ? resp.substring(sep + 4) : "";
        int code = wcaiParseStatusCode(header);
        wcaiTrace("http response " + path + " code=" + code + " len=" + text.length());
        if (code < 200 || code >= 300) {
            wcaiHttpLastError = "HTTP " + code;
            log("WeChatAI bridge HTTP " + code);
        } else {
            wcaiHttpLastError = "";
        }
        result = text;
    } catch (Throwable t) {
        wcaiHttpLastError = t.getClass().getSimpleName();
        wcaiTrace("http exception " + path + " " + wcaiHttpLastError);
        log("WeChatAI bridge exception: " + wcaiHttpLastError);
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
