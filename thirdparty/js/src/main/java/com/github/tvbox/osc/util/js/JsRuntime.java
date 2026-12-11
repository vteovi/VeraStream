package com.github.tvbox.osc.util.js;

import android.content.Context;

import com.whl.quickjs.android.QuickJSLoader;

/**
 * JS 运行时入口：初始化 QuickJS 原生库与模块加载器。
 * 只在第一次调用时真正加载 .so，之后复用结果。
 */
public final class JsRuntime {

    private static volatile Boolean supported;

    private JsRuntime() {
    }

    /** 当前设备能否启动 QuickJS（缺少对应 ABI 的 .so 时返回 false）。 */
    public static boolean prepare(Context context) {
        if (supported != null) return supported;
        synchronized (JsRuntime.class) {
            if (supported != null) return supported;
            try {
                FileUtils.init(context);
                QuickJSLoader.init();
                supported = true;
            } catch (Throwable e) {
                LOG.e(e);
                supported = false;
            }
            return supported;
        }
    }
}
