package com.maoge.tv;

import android.util.Base64;

import java.nio.charset.StandardCharsets;

/**
 * 内置地址轻量混淆：明文按固定密钥逐字节异或后再 Base64，只有本应用能在运行时还原，
 * 反编译只能看到密文。远程配置（builtin.txt）里的地址同样可以用 enc: 前缀承载密文，
 * 加载时自动解密，明文与密文配置可以混用，不影响换源。
 */
final class Obf {

    private static final byte[] KEY = "MGTV#2026.SecK3y!".getBytes(StandardCharsets.UTF_8);
    private static final String PREFIX = "enc:";

    private Obf() {
    }

    /** 解密内置密文；失败返回空串，由调用方按“地址为空”处理。 */
    static String d(String cipher) {
        if (cipher == null) return "";
        String s = cipher.trim();
        if (s.isEmpty()) return "";
        try {
            byte[] raw = Base64.decode(s, Base64.NO_WRAP);
            for (int i = 0; i < raw.length; i++) {
                raw[i] ^= KEY[i % KEY.length];
            }
            return new String(raw, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    /** 配置值解封：enc: 开头按密文解密并去掉前缀，其它原样返回。 */
    static String unseal(String value) {
        if (value == null) return "";
        String s = value.trim();
        if (s.length() <= PREFIX.length()
                || !s.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return s;
        }
        return d(s.substring(PREFIX.length()));
    }

    /**
     * 加密成 enc: 密文。远程配置本身是明文，取回后落本地缓存时用它加密，
     * 保证软件里（缓存文件、界面）看不到明文地址。
     */
    static String seal(String plain) {
        if (plain == null || plain.isEmpty()) return "";
        byte[] raw = plain.getBytes(StandardCharsets.UTF_8);
        for (int i = 0; i < raw.length; i++) {
            raw[i] ^= KEY[i % KEY.length];
        }
        return PREFIX + Base64.encodeToString(raw, Base64.NO_WRAP);
    }

    /** 诊断弹窗展示用：只留协议、小段主机名和末尾文件名，避免整条线路被截图外流。 */
    static String mask(String url) {
        if (url == null) return "";
        String s = url.trim();
        if (s.isEmpty()) return "";
        int scheme = s.indexOf("://");
        String head = scheme > 0 ? s.substring(0, scheme + 3) : "";
        String rest = scheme > 0 ? s.substring(scheme + 3) : s;
        int slash = rest.indexOf('/');
        String host = slash < 0 ? rest : rest.substring(0, slash);
        String hostHead = host.length() <= 6 ? host : host.substring(0, 6);
        String name = "";
        int q = rest.lastIndexOf('/');
        if (q >= 0 && q + 1 < rest.length()) {
            name = rest.substring(q + 1);
            int cut = name.indexOf('?');
            if (cut > 0) name = name.substring(0, cut);
        }
        return head + hostHead + "***/***" + (name.isEmpty() ? "" : "/" + name);
    }
}
