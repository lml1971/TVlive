package com.maoge.tv;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * 本地接口文件：把用户通过系统文件选择器选中的文件复制到应用私有目录，
 * 之后用 file:// 地址当作普通接口地址使用（直播源、直播脚本、点播接口均可）。
 */
public final class LocalConfig {

    public static final String SCHEME = "file://";
    private static final long MAX = 8L * 1024 * 1024;
    /** 视频背景等媒体文件允许更大体积。 */
    public static final long MAX_MEDIA = 512L * 1024 * 1024;

    private LocalConfig() {
    }

    public static File dir(Context c) {
        File d = new File(c.getApplicationContext().getFilesDir(), "local");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static boolean isLocal(String url) {
        return url != null && url.startsWith(SCHEME);
    }

    /** 复制所选文件到私有目录并返回 file:// 地址；slot 为固定槽位名，避免路径注入。 */
    public static String importFrom(Context c, Uri uri, String slot) throws IOException {
        return importFrom(c, uri, slot, MAX);
    }

    /** 同上，maxBytes 用于背景视频这类大文件。 */
    public static String importFrom(Context c, Uri uri, String slot, long maxBytes) throws IOException {
        if (uri == null) throw new IOException("没有选择文件");
        File dst = new File(dir(c), slot + ext(c, uri));
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("无法读取所选文件");
            try (OutputStream out = new FileOutputStream(dst)) {
                byte[] buf = new byte[64 * 1024];
                long total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > maxBytes) {
                        throw new IOException("文件超过 " + (maxBytes / (1024 * 1024)) + "MB");
                    }
                    out.write(buf, 0, n);
                }
            }
        }
        if (dst.length() == 0) {
            //noinspection ResultOfMethodCallIgnored
            dst.delete();
            throw new IOException("文件是空的");
        }
        return SCHEME + dst.getAbsolutePath();
    }

    /** 读取本地接口文件，只允许应用私有 local 目录，防止 file:// 变成任意文件读取。 */
    public static byte[] readBytes(Context c, String fileUrl) throws IOException {
        File base = dir(c);
        File f = new File(fileUrl.substring(SCHEME.length()));
        String path = f.getAbsolutePath();
        if (!path.startsWith(base.getAbsolutePath() + File.separator)) {
            throw new IOException("只支持应用内导入的本地文件");
        }
        if (!f.exists()) throw new IOException("本地文件已丢失，请重新选择");
        if (f.length() > MAX) throw new IOException("文件超过 8MB");
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.max(1024, f.length()));
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    /**
     * SAF 的 content:// 地址常常没有文件名（例如 document/123、msf:xx），
     * 必须先查 DISPLAY_NAME，否则扩展名校验会把合法文件全部拒之门外。
     */
    public static String displayName(Context c, Uri uri) {
        if (uri == null) return "";
        try (Cursor cur = c.getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int i = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) {
                    String n = cur.getString(i);
                    if (n != null && !n.trim().isEmpty()) return n.trim();
                }
            }
        } catch (Throwable ignored) {
        }
        String n = uri.getLastPathSegment();
        return n == null ? "" : n;
    }

    /** 保留原文件扩展名（脚本要靠 .js/.py 判定类型），异常扩展名一律按 .txt 处理。 */
    private static String ext(Context c, Uri uri) {
        String name = displayName(c, uri);
        if (name == null) return ".txt";
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) return ".txt";
        String e = name.substring(dot).toLowerCase(Locale.US);
        if (e.length() > 6) return ".txt";
        for (int i = 1; i < e.length(); i++) {
            if (!Character.isLetterOrDigit(e.charAt(i))) return ".txt";
        }
        return e;
    }
}
