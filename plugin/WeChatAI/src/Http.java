// WeChatAI 插件 HTTP 客户端（原生 Socket，避免明文/localhost 策略影响）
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
    Socket socket = null;
    String result = null;
    try {
        socket = new Socket();
        socket.connect(new InetSocketAddress(wcaiBridgeHost, wcaiBridgePort), 5000);
        socket.setSoTimeout(timeoutMs);
        OutputStream os = socket.getOutputStream();
        byte[] bodyBytes = (body == null) ? new byte[0] : body.getBytes("UTF-8");
        StringBuilder req = new StringBuilder();
        req.append(method).append(" ").append(path).append(" HTTP/1.1\r\n");
        req.append("Host: ").append(wcaiBridgeHost).append(":").append(wcaiBridgePort).append("\r\n");
        req.append("Content-Type: application/json; charset=utf-8\r\n");
        req.append("Accept: application/json\r\n");
        if (wcaiBridgeToken != null && wcaiBridgeToken.length() > 0) {
            req.append("X-WCAI-Token: ").append(wcaiBridgeToken).append("\r\n");
        }
        req.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
        req.append("Connection: close\r\n\r\n");
        os.write(req.toString().getBytes("UTF-8"));
        if (bodyBytes.length > 0) os.write(bodyBytes);
        os.flush();
        InputStream in = socket.getInputStream();
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n = in.read(buf);
        while (n > 0) {
            all.write(buf, 0, n);
            if (all.size() > 6 * 1024 * 1024) break;
            n = in.read(buf);
        }
        byte[] resp = all.toByteArray();
        int sep = wcaiHeaderEnd(resp);
        String header = (sep > 0) ? new String(resp, 0, sep, "UTF-8") : "";
        int code = wcaiParseStatusCode(header);
        wcaiHttpLastCode = code;
        byte[] bodyArr;
        if (sep > 0) {
            bodyArr = new byte[resp.length - sep - 4];
            System.arraycopy(resp, sep + 4, bodyArr, 0, bodyArr.length);
        } else {
            bodyArr = new byte[0];
        }
        String text;
        if (header.toLowerCase().indexOf("transfer-encoding: chunked") >= 0) {
            text = wcaiDecodeChunked(bodyArr);
        } else {
            text = new String(bodyArr, "UTF-8");
        }
        wcaiHttpLastBody = text;
        if (code < 200 || code >= 300) {
            wcaiHttpLastError = "HTTP " + code + ": " + wcaiShortText(text);
            log("WeChatAI bridge HTTP " + code + " " + wcaiShortText(text));
        }
        result = text;
    } catch (Throwable t) {
        wcaiHttpLastError = String.valueOf(t);
        log("WeChatAI bridge exception: " + t);
        result = null;
    } finally {
        try { if (socket != null) socket.close(); } catch (Throwable t2) {}
    }
    return result;
}

int wcaiHeaderEnd(byte[] data) {
    for (int i = 0; i < data.length - 3; i++) {
        if (data[i] == 13 && data[i+1] == 10 && data[i+2] == 13 && data[i+3] == 10) return i;
    }
    return -1;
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

String wcaiDecodeChunked(byte[] data) {
    try {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int pos = 0;
        while (pos < data.length) {
            int lineEnd = pos;
            while (lineEnd + 1 < data.length && !(data[lineEnd] == 13 && data[lineEnd+1] == 10)) lineEnd++;
            String sizeLine = new String(data, pos, lineEnd - pos, "UTF-8").trim();
            int semi = sizeLine.indexOf(';');
            if (semi > 0) sizeLine = sizeLine.substring(0, semi);
            int size = Integer.parseInt(sizeLine.trim(), 16);
            if (size == 0) break;
            int start = lineEnd + 2;
            out.write(data, start, size);
            pos = start + size + 2;
        }
        return new String(out.toByteArray(), "UTF-8");
    } catch (Throwable t) {
        return new String(data, "UTF-8");
    }
}

String wcaiShortText(String s) {
    if (s == null) return "";
    if (s.length() <= 160) return s;
    return s.substring(0, 160) + "...";
}