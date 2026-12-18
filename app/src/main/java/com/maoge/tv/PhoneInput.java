package com.maoge.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.UUID;

/**
 * 手机扫码输入：电视显示二维码，手机打开局域网页面输入文字，回填到电视。
 * 输入页地址带一次性随机令牌，且限制请求行长度与输入长度，避免同网段随意注入。
 */
public final class PhoneInput {

    private static final String TAG = "PhoneInput";
    private static final int MAX_LINE = 8192;
    private static final int MAX_TEXT = 4000;

    public interface OnText {
        void onText(String text);
    }

    /** 带名称的一次提交：name 可为空，text 为地址/内容。 */
    public interface OnInput {
        void onSubmit(String name, String text);
    }

    private PhoneInput() {
    }

    public static void show(Activity activity, String title, String hint, String initial, OnText onText) {
        show(activity, title, hint, false, (name, text) -> onText.onText(text));
    }

    /** 接口录入用：手机页同时提供“名称”和“地址”，提交后直接追加一个独立接口。 */
    public static void showNamed(Activity activity, String title, String hint, OnInput onInput) {
        show(activity, title, hint, true, onInput);
    }

    private static void show(Activity activity, String title, String hint,
                             boolean needName, OnInput onInput) {
        if (activity == null || activity.isFinishing()) return;
        String ip = lanIp();
        if (ip == null) {
            Util.toast(activity, "未获取到局域网地址，请先把电视连上 Wi-Fi");
            return;
        }
        final String token = UUID.randomUUID().toString().replace("-", "");
        final InputServer server = new InputServer(token, needName);
        try {
            server.start((name, text) -> activity.runOnUiThread(() -> {
                onInput.onSubmit(name, text);
                Util.toast(activity, needName ? "已收到手机提交的接口" : "已收到手机输入");
            }));
        } catch (IOException e) {
            Util.toast(activity, "启动手机输入服务失败：" + e.getMessage());
            return;
        }
        final String url = "http://" + ip + ":" + server.port() + "/t/" + token + "/";

        int pad = Util.dp(activity, 20);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(pad, pad / 2, pad, 0);

        Bitmap bmp = qr(url, Util.dp(activity, 220));
        ImageView iv = new ImageView(activity);
        iv.setImageBitmap(bmp);
        iv.setBackgroundColor(Color.WHITE);
        int qp = Util.dp(activity, 10);
        iv.setPadding(qp, qp, qp, qp);
        box.addView(iv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView addr = new TextView(activity);
        addr.setText(url);
        addr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        addr.setGravity(Gravity.CENTER);
        addr.setTextIsSelectable(true);
        addr.setPadding(0, pad / 2, 0, 0);
        box.addView(addr);

        TextView tip = new TextView(activity);
        tip.setText((hint == null || hint.isEmpty()
                ? "用手机相机/浏览器扫码打开，同一 Wi-Fi 下输入后自动回填" : hint)
                + (needName ? "\n手机页可同时填写接口名称；每提交一次新增一个独立接口"
                : "")
                + "\n若手机打不开页面，请确认手机与电视连同一个 Wi-Fi；也可直接在电视输入框填写");
        tip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tip.setGravity(Gravity.CENTER);
        tip.setPadding(0, pad / 3, 0, 0);
        box.addView(tip);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(title == null ? "手机扫码输入" : title)
                .setView(box)
                .setNegativeButton("关闭", null)
                .setOnDismissListener(d -> server.stop())
                .create();
        dialog.show();
    }

    /** 生成二维码位图；设置页的仓库码也用它，保证扫码尺寸一致。 */
    static Bitmap qr(String content, int size) {
        try {
            BitMatrix m = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size);
            int[] pixels = new int[size * size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    pixels[y * size + x] = m.get(x, y) ? 0xFF000000 : 0xFFFFFFFF;
                }
            }
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            bmp.setPixels(pixels, 0, size, 0, 0, size, size);
            return bmp;
        } catch (Exception e) {
            return null;
        }
    }

    private static String lanIp() {
        String fallback = null;
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) continue;
                    if (addr.isSiteLocalAddress()) return addr.getHostAddress();
                    if (fallback == null) fallback = addr.getHostAddress();
                }
            }
        } catch (Exception ignored) {
        }
        return fallback;
    }

    private static final class InputServer {
        private final String token;
        private final boolean needName;
        private ServerSocket socket;
        private volatile boolean closed;

        InputServer(String token, boolean needName) {
            this.token = token;
            this.needName = needName;
        }

        void start(OnInput cb) throws IOException {
            socket = new ServerSocket(0);
            Thread t = new Thread(() -> {
                while (!closed) {
                    Socket s = null;
                    try {
                        s = socket.accept();
                        s.setSoTimeout(15000);
                        handle(s, cb);
                    } catch (IOException e) {
                        // 单个连接异常不应终止服务；仅在服务已关闭时退出
                        if (closed) break;
                    } catch (Exception e) {
                        if (closed) break;
                    } finally {
                        closeQuietly(s);
                    }
                }
            }, "phone-input");
            t.setDaemon(true);
            t.start();
        }

        int port() {
            return socket == null ? 0 : socket.getLocalPort();
        }

        void stop() {
            closed = true;
            try {
                if (socket != null) socket.close();
            } catch (IOException ignored) {
            }
        }

        private void handle(Socket s, OnInput cb) throws IOException {
            BufferedReader reader = new BufferedReader(new InputStreamReader(
                    s.getInputStream(), StandardCharsets.ISO_8859_1), 4096);
            String line = reader.readLine();
            if (line == null) return;
            // 必须先读完整个请求头再响应：否则浏览器仍在发送请求头时服务端提前关闭连接，
            // 手机端可能收到 RST 而丢弃响应，表现为“扫码后页面不出现输入框”。
            String header;
            while ((header = reader.readLine()) != null && !header.isEmpty()) {
                if (header.length() > MAX_LINE) break;
            }
            String[] parts = line.split(" ");
            String path = parts.length > 1 ? parts[1] : "/";
            String base = "/t/" + token;
            if (!path.startsWith(base)) {
                write(s, 403, page("已失效", "<p class=\"ok\">链接已失效，请在电视上重新打开扫码输入</p>"));
                return;
            }
            String rest = path.substring(base.length());
            if (rest.startsWith("/send")) {
                String text = param(path, "t");
                if (text == null) text = "";
                text = text.trim();
                if (text.length() > MAX_TEXT) text = text.substring(0, MAX_TEXT);
                String name = needName ? param(path, "n") : null;
                name = name == null ? "" : name.trim();
                if (name.length() > MAX_TEXT) name = name.substring(0, MAX_TEXT);
                cb.onSubmit(name, text);
                String ok = needName && !name.isEmpty()
                        ? "<p class=\"ok\">已添加：<b>" + escape(name) + "</b><br>"
                        + escape(text) + "</p>"
                        : "<p class=\"ok\">已发送：" + escape(text) + "</p>";
                write(s, 200, page("已发送到电视",
                        ok + "<p><a href=\"" + base + "/\">继续添加下一个</a></p>"));
            } else {
                write(s, 200, page(needName ? "添加接口" : "手机输入", form(base)));
            }
        }

        private String form(String base) {
            String nameField = needName
                    ? "<input name=\"n\" autocomplete=\"off\" placeholder=\"接口名称（可选，留空自动编号）\">"
                    : "";
            return "<form method=\"get\" action=\"" + base + "/send\">"
                    + nameField
                    + "<input name=\"t\" autofocus autocomplete=\"off\" autocapitalize=\"off\" "
                    + "spellcheck=\"false\" placeholder=\"粘贴或输入完整地址，然后点发送\">"
                    + "<button type=\"submit\">"
                    + (needName ? "添加到电视" : "发送到电视") + "</button></form>"
                    + (needName ? "<p class=\"tip\">每发送一次就会新增一个独立接口，"
                    + "可用“继续添加下一个”继续录入。</p>" : "");
        }

        private String page(String title, String content) {
            return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">"
                    + "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
                    + "<title>" + title + "</title><style>"
                    + "body{font-family:sans-serif;margin:0;padding:24px;background:#f4f6f8;color:#1a1a1a}"
                    + "h2{font-size:20px;margin:0 0 12px}"
                    + "input{width:100%;box-sizing:border-box;font-size:18px;padding:14px;"
                    + "border:1px solid #bbb;border-radius:10px;margin-bottom:14px}"
                    + "button{width:100%;font-size:18px;padding:14px;border:0;border-radius:10px;"
                    + "background:#1e88e5;color:#fff}"
                    + ".ok{background:#e8f5e9;border-radius:10px;padding:14px;word-break:break-all}"
                    + ".tip{color:#666;font-size:14px;line-height:1.6}"
                    + "a{color:#1e88e5}</style></head><body>"
                    + "<h2>" + title + "</h2>" + content + "</body></html>";
        }

        private String param(String path, String name) {
            int q = path.indexOf('?');
            if (q < 0) return null;
            String query = path.substring(q + 1);
            for (String kv : query.split("&")) {
                int eq = kv.indexOf('=');
                if (eq <= 0) continue;
                String k = decode(kv.substring(0, eq));
                if (name.equals(k)) return decode(kv.substring(eq + 1));
            }
            return null;
        }

        private String decode(String s) {
            try {
                return URLDecoder.decode(s, "UTF-8");
            } catch (UnsupportedEncodingException e) {
                return s;
            }
        }

        private String escape(String s) {
            if (s == null) return "";
            return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
        }

        private void write(Socket s, int code, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            String reason = code == 200 ? "OK" : "Forbidden";
            String head = "HTTP/1.1 " + code + " " + reason + "\r\n"
                    + "Content-Type: text/html; charset=utf-8\r\n"
                    + "Content-Length: " + bytes.length + "\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = s.getOutputStream();
            out.write(head.getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
            // 半关闭输出流，干净地告知浏览器响应已结束，降低被 RST 截断的概率
            try {
                s.shutdownOutput();
            } catch (IOException ignored) {
            }
        }

        private void closeQuietly(Socket s) {
            if (s == null) return;
            try {
                s.close();
            } catch (IOException e) {
                Log.w(TAG, "close socket: " + e.getMessage());
            }
        }
    }
}
