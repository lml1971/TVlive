package com.github.catvod.utils;

import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** TVBox Crypto 兼容实现（sha256 / 随机串 / AES），供 jar 爬虫调用。 */
public final class Crypto {

    private Crypto() {
    }

    public static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest((input == null ? "" : input).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static String randomUrlSafe(int len) {
        int n = Math.max(1, len);
        byte[] buf = new byte[(n * 3 + 3) / 4 + 3];
        new SecureRandom().nextBytes(buf);
        String s = Base64.encodeToString(buf, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        return s.length() > n ? s.substring(0, n) : s;
    }

    /**
     * best-effort AES：参数顺序与 catvod 对齐为
     * (data, dataIsBase64, key, keyIsBase64, iv, mode, encrypt)。
     */
    public static String aes(String data, boolean dataIsBase64, String key, boolean keyIsBase64,
                             String iv, String mode, boolean encrypt) {
        try {
            byte[] input = dataIsBase64
                    ? Base64.decode(data == null ? "" : data, Base64.DEFAULT)
                    : (data == null ? new byte[0] : data.getBytes(StandardCharsets.UTF_8));
            byte[] keyBytes = keyIsBase64
                    ? Base64.decode(key == null ? "" : key, Base64.DEFAULT)
                    : (key == null ? new byte[0] : key.getBytes(StandardCharsets.UTF_8));
            String transformation = (mode != null && mode.toUpperCase().contains("ECB"))
                    ? "AES/ECB/PKCS5Padding" : "AES/CBC/PKCS5Padding";
            Cipher cipher = Cipher.getInstance(transformation);
            SecretKeySpec ks = new SecretKeySpec(keyBytes, "AES");
            if (transformation.contains("CBC")) {
                byte[] ivBytes = iv == null ? new byte[16] : iv.getBytes(StandardCharsets.UTF_8);
                if (ivBytes.length != 16) ivBytes = java.util.Arrays.copyOf(ivBytes, 16);
                cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, ks,
                        new IvParameterSpec(ivBytes));
            } else {
                cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE, ks);
            }
            byte[] out = cipher.doFinal(input);
            return Base64.encodeToString(out, Base64.NO_WRAP);
        } catch (Exception e) {
            return "";
        }
    }
}
