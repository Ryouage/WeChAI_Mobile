// WeChatAI 插件 HTTP 客户端（SocketChannel 限时写入，Socket 分块读取）
import java.net.*;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.SocketChannel;

String wcaiHttpLastError = "";

String wcaiHttpGet(String path) {
    return wcaiHttpRequest("GET", path, "", 8000);
}

String wcaiHttpPost(String path, String body, int timeoutMs) {
    return wcaiHttpRequest("POST", path, body, timeoutMs);
}

String wcaiHttpRequest(String method, String path, String body, int timeoutMs) {
    long deadline = System.nanoTime() + ((long) timeoutMs) * 1000000L;
    wcaiTrace("http " + method + " " + path + " timeout=" + timeoutMs);
    SocketChannel channel = null;
    String result = null;
    String error = "";
    String bridgeHost = wcaiBridgeHost;
    if (!wcaiIsValidLoopbackHost(bridgeHost)) {
        wcaiHttpLastError = "loopback_required";
        return null;
    }
    if (!wcaiIsValidPort(wcaiBridgePort)) {
        wcaiHttpLastError = "invalid_port";
        return null;
    }
    String bodyText = (body == null) ? "" : body;
    byte[] bodyBytes = bodyText.getBytes(java.nio.charset.StandardCharsets.UTF_8);
    if (bodyBytes.length > 2097152) {
        wcaiHttpLastError = "payload_too_large";
        return null;
    }
    try {
        InetSocketAddress address = new InetSocketAddress(bridgeHost, wcaiBridgePort);
        channel = SocketChannel.open();
        Socket socket = channel.socket();
        socket.setSendBufferSize(16384);
        long connectRemaining = deadline - System.nanoTime();
        if (connectRemaining <= 0L) throw new SocketTimeoutException();
        socket.connect(address, (int) Math.min(5000L, Math.max(1L, connectRemaining / 1000000L)));
        String req = method + " " + path + " HTTP/1.1\r\n"
            + "Host: " + bridgeHost + ":" + wcaiBridgePort + "\r\n"
            + "Content-Type: application/json; charset=utf-8\r\n"
            + "Accept: application/json\r\n"
            + (wcaiBridgeToken != null && wcaiBridgeToken.length() > 0 ? ("X-WCAI-Token: " + wcaiBridgeToken + "\r\n") : "")
            + "Content-Length: " + bodyBytes.length + "\r\n"
            + "Connection: close\r\n\r\n";
        channel.configureBlocking(false);
        wcaiHttpWrite(channel, ByteBuffer.wrap(req.getBytes("UTF-8")), deadline);
        wcaiHttpWrite(channel, ByteBuffer.wrap(bodyBytes), deadline);
        channel.configureBlocking(true);
        // 分块读取字节后一次性按 UTF-8 解码（仅用局部 byte[]，不作脚本方法参数）：
        // 不能用逐字符解释执行——响应带媒体 base64 时会极慢甚至卡住 worker。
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
            error = "HTTP " + code;
            if (!"/v1/contacts".equals(path)) log("WeChatAI bridge HTTP " + code);
        }
        result = text;
    } catch (Throwable t) {
        error = t.getClass().getSimpleName();
        if (t instanceof InterruptedException) Thread.currentThread().interrupt();
        wcaiTrace("http exception " + path + " " + error);
        if (!"/v1/contacts".equals(path)) log("WeChatAI bridge exception: " + error);
        result = null;
    } finally {
        try { if (channel != null) channel.close(); } catch (Throwable t2) {}
    }
    wcaiHttpLastError = error;
    return result;
}

void wcaiHttpWrite(SocketChannel channel, ByteBuffer bytes, long deadline) {
    // 非阻塞分块写的真机回环行为待验证（harness 夹具为最坏情形），见 docs/06 §18.27。
    int end = bytes.limit();
    while (bytes.position() < end) {
        if (deadline - System.nanoTime() <= 0L) throw new SocketTimeoutException();
        bytes.limit(Math.min(end, bytes.position() + 4096));
        if (channel.write(bytes) == 0) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0L) throw new SocketTimeoutException();
            Thread.sleep(Math.min(5L, Math.max(1L, remaining / 1000000L)));
        }
    }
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
