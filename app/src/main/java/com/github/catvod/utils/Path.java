package com.github.catvod.utils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** TVBox Path 工具兼容实现。 */
public final class Path {

    private Path() {
    }

    public static List<File> list(File dir) {
        List<File> out = new ArrayList<>();
        if (dir == null || !dir.isDirectory()) return out;
        File[] fs = dir.listFiles();
        if (fs != null) {
            for (File f : fs) out.add(f);
        }
        return out;
    }

    public static void move(File from, File to) {
        if (from == null || to == null) return;
        File parent = to.getParentFile();
        if (parent != null) parent.mkdirs();
        if (from.renameTo(to)) return;
        try (InputStream in = new FileInputStream(from);
             OutputStream out = new FileOutputStream(to)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            //noinspection ResultOfMethodCallIgnored
            from.delete();
        } catch (Exception ignored) {
        }
    }
}
