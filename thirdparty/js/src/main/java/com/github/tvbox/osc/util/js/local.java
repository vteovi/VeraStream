package com.github.tvbox.osc.util.js;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Keep;

import com.whl.quickjs.wrapper.Function;

/**
 * drpy 里的 localStorage：JS 侧调用 local.get/set/delete，
 * 宿主用 SharedPreferences 落盘，脚本升级后缓存还在。
 */
public class local {

    private static final String PREFS = "js_runtime_local";

    private static SharedPreferences prefs() {
        return FileUtils.app().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String key(String str, String str2) {
        return "jsRuntime_" + str + "_" + str2;
    }

    @Keep
    @Function
    public void delete(String str, String str2) {
        try {
            prefs().edit().remove(key(str, str2)).apply();
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    @Keep
    @Function
    public String get(String str, String str2) {
        try {
            return prefs().getString(key(str, str2), "");
        } catch (Exception e) {
            return str2;
        }
    }

    @Keep
    @Function
    public void set(String str, String str2, String str3) {
        try {
            prefs().edit().putString(key(str, str2), str3).apply();
        } catch (Exception e) {
            LOG.e(e);
        }
    }
}
