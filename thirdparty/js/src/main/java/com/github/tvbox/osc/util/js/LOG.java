package com.github.tvbox.osc.util.js;

import android.util.Log;

/** JS 运行时日志，统一打一个 tag，方便按源排查。 */
public class LOG {

    private static final String TAG = "JsRuntime";

    public static void i(String message) {
        Log.i(TAG, message);
    }

    public static void e(Throwable throwable) {
        Log.e(TAG, "JS 源执行出错", throwable);
    }
}
