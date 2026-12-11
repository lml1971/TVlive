package com.maoge.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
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
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;

/**
 * 手机扫码输入：电视显示二维码，手机打开局域网页面输入文字，回填到电视。
 */
public final class PhoneInput {

    public interface OnText {
        void onText(String text);
    }

    private PhoneInput() {
    }

    public static void show(Activity activity, String title, String hint, String initial, OnText onText) {
        if (activity == null || activity.isFinishing()) return;
        String ip = lanIp();
        if (ip == null) {
            Util.toast(activity, "未获取到局域网地址，请先把电视连上 Wi-Fi");
            return;
        }
        final InputServer server = new InputServer();
        try {
            server.start(text -> activity.runOnUiThread(() -> {
                onText.onText(text);
                Util.toast(activity, "已收到手机输入");
            }));
        } catch (IOException e) {
            Util.toast(activity, "启动手机输入服务失败：" + e.getMessage());
            return;
        }
        final String url = "http://" + ip + ":" + server.port() + "/";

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
        addr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        addr.setGravity(Gravity.CENTER);
        addr.setPadding(0, pad / 2, 0, 0);
        box.addView(addr);

        TextView tip = new TextView(activity);
        tip.setText(hint == null || hint.isEmpty()
                ? "用手机相机/浏览器扫码打开，同一 Wi-Fi 下输入后自动回填" : hint);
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

    private static Bitmap qr(String content, int size) {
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
        try {
            for (NetworkInterface nif : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (InetAddress addr : Collections.list(nif.getInetAddresses())) {
                    if (addr instanceof Inet4Address && addr.isSiteLocalAddress()) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static final class InputServer {
        private ServerSocket socket;
        private volatile boolean closed;

        void start(OnText cb) throws IOException {
            socket = new ServerSocket(0);
            Thread t = new Thread(() -> {
                while (!closed) {
                    try (Socket s = socket.accept()) {
                        handle(s, cb);
                    } catch (Exception e) {
                        if (!closed) break;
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

        private void handle(Socket s, OnText cb) {
            try {
                BufferedReader in = new BufferedReader(new InputStreamReader(
                        s.getInputStream(), StandardCharsets.UTF_8));
                String line = in.readLine();
                if (line == null) return;
                // GET /?t=xxx HTTP/1.1
                String[] parts = line.split(" ");
                String path = parts.length > 1 ? parts[1] : "/";
                String body;
                if (path.startsWith("/send")) {
                    String text = param(path, "t");
                    if (text == null) text = "";
                    cb.onText(text.trim());
                    body = page("已发送到电视",
                            "<p class=\"ok\">已发送：" + escape(text) + "</p>"
                                    + "<p><a href=\"/\">继续输入</a></p>");
                } else {
                    body = page("手机输入", form());
                }
                write(s, body);
            } catch (Exception ignored) {
            }
        }

        private String form() {
            return "<form method=\"get\" action=\"/send\">"
                    + "<input name=\"t\" autofocus autocomplete=\"off\" placeholder=\"在这里输入\">"
                    + "<button type=\"submit\">发送到电视</button></form>";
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
            try {
                return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
            } catch (Exception e) {
                return s;
            }
        }

        private void write(Socket s, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            String head = "HTTP/1.1 200 OK\r\n"
                    + "Content-Type: text/html; charset=utf-8\r\n"
                    + "Content-Length: " + bytes.length + "\r\n"
                    + "Cache-Control: no-store\r\n"
                    + "Connection: close\r\n\r\n";
            OutputStream out = s.getOutputStream();
            out.write(head.getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
        }
    }
}
