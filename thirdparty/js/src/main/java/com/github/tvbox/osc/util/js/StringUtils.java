package com.github.tvbox.osc.util.js;

/** HtmlParser 用到的少量字符串判空。 */
public class StringUtils {

    public static boolean isEmpty(CharSequence value) {
        return value == null || value.length() == 0;
    }

    public static boolean isNotEmpty(CharSequence value) {
        return !isEmpty(value);
    }
}
