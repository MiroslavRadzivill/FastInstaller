package com.custom.fastinstaller;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.Locale;

public final class WifiReceiverServer {

    public interface Listener {
        void onStatus(String status);
        void onFileReceived(File file);
    }

    private final Context appContext;
    private final Listener listener;
    private volatile boolean running = false;
    private volatile ServerSocket serverSocket;
    private Thread acceptThread;
    private Thread timeoutThread;
    private int port = 8088;
    private volatile String token = "";
    private final SecurityGuards.PinRateLimiter pinLimiter = new SecurityGuards.PinRateLimiter();

    public WifiReceiverServer(Context context, Listener listener) {
        this.appContext = context.getApplicationContext();
        this.listener = listener;
    }

    public String getToken() {
        return token;
    }

    public int start() throws Exception {
        if (running) return port;
        int code = 100000 + new java.security.SecureRandom().nextInt(900000);
        token = String.valueOf(code);
        pinLimiter.reset();
        try {
            serverSocket = new ServerSocket(8088);
            serverSocket.setReuseAddress(true);
            port = 8088;
        } catch (Exception e) {
            serverSocket = new ServerSocket(0);
            port = serverSocket.getLocalPort();
        }
        running = true;
        acceptThread = new Thread(this::acceptLoop, "WifiReceiver");
        acceptThread.start();
        timeoutThread = new Thread(() -> {
            try {
                Thread.sleep(10L * 60_000L);
                if (running) {
                    stop();
                    listener.onStatus(appContext.getString(R.string.wifi_timeout_stopped));
                }
            } catch (InterruptedException ignored) {}
        }, "WifiTimeout");
        timeoutThread.start();
        return port;
    }

    public void stop() {
        running = false;
        ServerSocket ss = serverSocket;
        serverSocket = null;
        if (ss != null) {
            try { ss.close(); } catch (Throwable ignored) {}
        }
        if (acceptThread != null) {
            acceptThread.interrupt();
            acceptThread = null;
        }
        if (timeoutThread != null) {
            timeoutThread.interrupt();
            timeoutThread = null;
        }
    }

    public static String getLocalWifiIp() {
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            for (NetworkInterface ni : Collections.list(ifaces)) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                String name = ni.getName().toLowerCase(Locale.ROOT);
                if (!name.startsWith("wlan") && !name.startsWith("ap") && !name.startsWith("eth")) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
            for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InetAddress addr : Collections.list(ni.getInetAddresses())) {
                    if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "127.0.0.1";
    }

    private void acceptLoop() {
        while (running) {
            try {
                ServerSocket ss = serverSocket;
                if (ss == null || ss.isClosed()) break;
                Socket client = ss.accept();
                client.setSoTimeout(SecurityGuards.SOCKET_TIMEOUT_MS);
                new Thread(() -> handleClient(client), "WifiClient").start();
            } catch (Throwable ignored) {
                if (!running) break;
            }
        }
    }

    private static String extractQueryParam(String path, String key) {
        int q = path.indexOf('?');
        if (q < 0) return "";
        String qs = path.substring(q + 1);
        for (String pair : qs.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(key)) {
                try {
                    return URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                } catch (Throwable t) {
                    return pair.substring(eq + 1);
                }
            }
        }
        return "";
    }

    private void handleClient(Socket socket) {
        try (Socket s = socket;
             BufferedInputStream in = new BufferedInputStream(s.getInputStream(), 65536);
             OutputStream out = s.getOutputStream()) {

            String requestLine = readLine(in);
            if (requestLine == null || requestLine.isEmpty()) return;

            String[] parts = requestLine.split(" ");
            String method = parts.length > 0 ? parts[0] : "GET";
            String path = parts.length > 1 ? parts[1] : "/";

            long contentLength = -1L;
            int headerCount = 0;
            String line;
            while ((line = readLine(in)) != null && !line.isEmpty()) {
                headerCount++;
                if (headerCount > SecurityGuards.MAX_HEADERS) {
                    sendText(out, "431 Request Header Fields Too Large", "application/json; charset=utf-8", "{\"error\":\"too_many_headers\"}");
                    return;
                }
                int colon = line.indexOf(':');
                if (colon > 0) {
                    String key = line.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                    String val = line.substring(colon + 1).trim();
                    if ("content-length".equals(key)) {
                        try {
                            contentLength = Long.parseLong(val);
                        } catch (NumberFormatException ignored) {
                            sendText(out, "400 Bad Request", "application/json; charset=utf-8", "{\"error\":\"invalid_content_length\"}");
                            return;
                        }
                    }
                }
            }

            String reqToken = extractQueryParam(path, "t");

            if ("POST".equalsIgnoreCase(method) && path.startsWith("/upload")) {
                long now = System.currentTimeMillis();
                long waitMs = pinLimiter.remainingLockoutMs(now);
                if (waitMs > 0L) {
                    sendText(out, "429 Too Many Requests", "application/json; charset=utf-8",
                            "{\"error\":\"too_many_attempts\",\"retry_after_sec\":" + ((waitMs + 999L) / 1000L) + "}");
                    return;
                }
                if (!pinLimiter.verify(token, reqToken, now)) {
                    sendText(out, "403 Forbidden", "application/json; charset=utf-8", "{\"error\":\"invalid_token\"}");
                    return;
                }
                if (!SecurityGuards.isContentLengthAllowed(contentLength, SecurityGuards.MAX_UPLOAD_BYTES)) {
                    sendText(out, "413 Payload Too Large", "application/json; charset=utf-8", "{\"error\":\"upload_too_large\"}");
                    return;
                }
                String fileName = extractQueryParam(path, "name");
                if (fileName.isEmpty()) fileName = "upload.apk";
                String safe = SecurityGuards.sanitizeUploadName(fileName);

                File tmpDir = new File(appContext.getCacheDir(), "tmp_install");
                if (!tmpDir.exists()) tmpDir.mkdirs();
                File outFile = new File(tmpDir, "wifi_" + System.currentTimeMillis() + "_" + safe);

                listener.onStatus(appContext.getString(R.string.wifi_status_receiving, safe));
                long remaining = contentLength;
                long received = 0L;
                boolean tooLarge = false;
                try (FileOutputStream fos = new FileOutputStream(outFile)) {
                    byte[] buf = new byte[65536];
                    while (remaining != 0) {
                        int toRead = remaining > 0 ? (int) Math.min(buf.length, remaining) : buf.length;
                        int n = in.read(buf, 0, toRead);
                        if (n <= 0) break;
                        received += n;
                        if (received > SecurityGuards.MAX_UPLOAD_BYTES) {
                            tooLarge = true;
                            break;
                        }
                        fos.write(buf, 0, n);
                        if (remaining > 0) remaining -= n;
                    }
                }
                if (tooLarge) {
                    //noinspection ResultOfMethodCallIgnored
                    outFile.delete();
                    sendText(out, "413 Payload Too Large", "application/json; charset=utf-8", "{\"error\":\"upload_too_large\"}");
                    return;
                }

                sendText(out, "200 OK", "application/json; charset=utf-8", "{\"ok\":true}");
                listener.onStatus(appContext.getString(R.string.wifi_status_received, safe));
                listener.onFileReceived(outFile);
            } else {
                boolean tokenOk = token.isEmpty() || SecurityGuards.constantTimeEquals(token, reqToken);
                sendText(out, "200 OK", "text/html; charset=utf-8", buildUploadHtml(tokenOk ? token : ""));
            }
        } catch (Throwable t) {
            listener.onStatus(appContext.getString(R.string.wifi_status_error, t.getMessage()));
        }
    }

    private static String readLine(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\r') {
                in.mark(1);
                int next = in.read();
                if (next != '\n' && next != -1) {
                    in.reset();
                }
                break;
            } else if (b == '\n') {
                break;
            }
            if (sb.length() >= SecurityGuards.MAX_HEADER_LINE_BYTES) {
                throw new IllegalStateException("HTTP header line too long");
            }
            sb.append((char) b);
        }
        return (b == -1 && sb.length() == 0) ? null : sb.toString();
    }

    private static void sendText(OutputStream out, String status, String contentType, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String headers = "HTTP/1.1 " + status + "\r\n"
                + "Content-Type: " + contentType + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Connection: close\r\n\r\n";
        out.write(headers.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private String buildUploadHtml(String prefillToken) {
        java.util.Locale loc = appContext.getResources().getConfiguration().getLocales().get(0);
        String dir = android.text.TextUtils.getLayoutDirectionFromLocale(loc) == android.view.View.LAYOUT_DIRECTION_RTL ? "rtl" : "ltr";
        String safeTok = prefillToken != null ? prefillToken.replaceAll("[^0-9]", "") : "";
        return "<!DOCTYPE html><html lang='" + loc.getLanguage() + "' dir='" + dir + "'><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>" + appContext.getString(R.string.wifi_web_title) + "</title>"
                + "<style>"
                + "body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;"
                + "background:#0b1020;color:#eef2ff;font-family:system-ui,-apple-system,sans-serif;padding:20px}"
                + ".card{max-width:440px;width:100%;background:rgba(255,255,255,.07);border:1px solid rgba(255,255,255,.16);"
                + "border-radius:24px;padding:28px;text-align:center;backdrop-filter:blur(24px)}"
                + "h2{margin:0 0 8px;font-size:20px}p{margin:0 0 14px;color:#94a3b8;font-size:14px}"
                + ".pin{width:160px;padding:10px 12px;border-radius:12px;border:1px solid rgba(165,180,252,.35);"
                + "background:rgba(0,0,0,.3);color:#fff;font-size:18px;letter-spacing:4px;text-align:center;margin-bottom:14px}"
                + ".drop{border:2px dashed rgba(165,180,252,.45);border-radius:18px;padding:32px 16px;cursor:pointer}"
                + "#st{margin-top:14px;font-size:13px;color:#a5b4fc}"
                + "</style></head><body><div class='card'>"
                + "<h2>" + appContext.getString(R.string.wifi_web_heading) + "</h2>"
                + "<p>" + appContext.getString(R.string.wifi_web_desc) + "</p>"
                + "<input class='pin' id='tk' maxlength='6' placeholder='PIN' value='" + safeTok + "'"
                + (safeTok.isEmpty() ? "" : " style='display:none'") + ">"
                + "<div class='drop' id='drop'>" + appContext.getString(R.string.wifi_web_drop) + "</div>"
                + "<input type='file' id='fi' hidden>"
                + "<div id='st'>" + appContext.getString(R.string.wifi_web_ready) + "</div></div>"
                + "<script>"
                + "const d=document.getElementById('drop'),fi=document.getElementById('fi'),st=document.getElementById('st'),tk=document.getElementById('tk');"
                + "d.onclick=()=>fi.click();"
                + "d.ondragover=e=>{e.preventDefault();d.style.borderColor='#a5b4fc'};"
                + "d.ondrop=e=>{e.preventDefault();if(e.dataTransfer.files[0])send(e.dataTransfer.files[0])};"
                + "fi.onchange=()=>{if(fi.files[0])send(fi.files[0])};"
                + "function send(f){"
                + "const x=new XMLHttpRequest();x.open('POST','/upload?t='+encodeURIComponent(tk.value.trim())+'&name='+encodeURIComponent(f.name));"
                + "x.upload.onprogress=e=>{if(e.lengthComputable)st.textContent='" + appContext.getString(R.string.wifi_web_uploading).replace("'", "\\'") + "'+Math.round(e.loaded*100/e.total)+'%';};"
                + "x.onload=()=>{st.textContent=x.status===200?'" + appContext.getString(R.string.wifi_web_sent).replace("'", "\\'") + "':('HTTP '+x.status);};"
                + "x.onerror=()=>{st.textContent='" + appContext.getString(R.string.wifi_web_err).replace("'", "\\'") + "';};"
                + "x.send(f);}"
                + "</script></body></html>";
    }
}
