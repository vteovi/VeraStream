package com.verastream.chaquo;

import android.content.Context;

import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;

/**
 * Python 运行时入口：启动 Chaquopy，把 Python 侧的 app 模块拉起来，
 * 再用 {@link #spider(Context, String, String)} 把某一个 .py 源实例化成爬虫。
 */
public class Loader {

    private PyObject app;

    private synchronized void init(Context context) {
        if (app != null) return;
        Context appContext = context.getApplicationContext();
        if (!Python.isStarted()) Python.start(new AndroidPlatform(appContext));
        app = Python.getInstance().getModule("app");
    }

    /**
     * @param key 源的唯一标识，用作 Python 模块名，同时也是实例缓存键
     * @param api 已经下载到本地的 .py 文件绝对路径
     */
    public Spider spider(Context context, String key, String api) {
        init(context);
        return new Spider(app, app.callAttr("spider", key, api));
    }
}
