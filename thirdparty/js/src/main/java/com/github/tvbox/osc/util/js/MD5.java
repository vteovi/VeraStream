package com.github.tvbox.osc.util.js;

import java.security.MessageDigest;
import java.util.Locale;

/** JS 源需要用到的 MD5（模块名、缓存文件名）。 */
public class MD5 {

    public static String encode(String text) {
        try {
            MessageDigest digest = MessageDigest.getInstance("MD5");
            byte[] bytes = digest.digest(text.getBytes("UTF-8"));
            StringBuilder builder = new StringBuilder();
            for (byte b : bytes) builder.append(String.format(Locale.US, "%02x", b));
            return builder.toString();
        } catch (Exception e) {
            return String.valueOf(text.hashCode());
        }
    }
}
