package com.github.tvbox.osc.util.js;

import android.content.Context;
import android.text.TextUtils;
import android.util.Base64;

import com.whl.quickjs.wrapper.JSArray;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.JSUtils;
import com.whl.quickjs.wrapper.QuickJSContext;
import com.whl.quickjs.wrapper.UriUtil;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * TVBox 的 JS 爬虫源（`api` 指向 `.js`）执行入口。
 *
 * 与 jar / Python 爬虫一样，脚本最终要实现 init / home / category / detail /
 * search / play 这几个方法；这里负责把 QuickJS 的调用串起来，
 * 所有 JS 操作都放在单线程 executor 上（QuickJS 要求同线程访问）。
 *
 * drpy 的内置运行时（net.js / cat.js / cheerio / crypto-js 等）放在
 * assets/js/lib 下，由 {@link FileUtils} 读取。
 */
public class JsSpider {

    /** 单次 JS 调用的超时：脚本写死循环时不要让界面一直转圈。 */
    private static final long CALL_TIMEOUT_SECONDS = 30L;

    private final ExecutorService executor;
    private QuickJSContext ctx;
    private JSObject jsObject;
    private final String key;
    private final String api;
    private boolean cat;
    /** 最近的控制台输出：脚本只返回空结果时，把它附到错误提示里方便定位。 */
    private final ArrayDeque<String> consoleLogs = new ArrayDeque<>();

    public JsSpider(Context context, String key, String api) throws Exception {
        FileUtils.init(context);
        this.key = "J" + MD5.encode(key);
        this.api = api;
        this.executor = Executors.newSingleThreadExecutor();
        initializeJS();
    }

    private void submit(Runnable runnable) {
        executor.submit(runnable);
    }

    private <T> Future<T> submit(Callable<T> callable) {
        return executor.submit(callable);
    }

    private Object call(String func, Object... args) throws Exception {
        CompletableFuture<Object> future = executor.submit(() -> Async.run(jsObject, func, args)).get();
        try {
            return future.get(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new IllegalStateException("JS 源执行超时：" + func);
        }
    }

    private JSObject cfg(String ext) {
        JSObject cfg = ctx.createJSObject();
        cfg.set("stype", 3);
        cfg.set("skey", key);
        if (Json.invalid(ext)) cfg.set("ext", ext);
        else cfg.set("ext", (JSObject) ctx.parse(ext));
        return cfg;
    }

    public void init(final String extend) throws Exception {
        Object arg = submit(() -> {
            if (cat) return (Object) cfg(extend);
            return Json.valid(extend) ? (Object) ctx.parse(extend) : (Object) extend;
        }).get();
        call("init", arg);
    }

    public String homeContent(boolean filter) throws Exception {
        return (String) call("home", filter);
    }

    public String homeVideoContent() throws Exception {
        return (String) call("homeVod");
    }

    public String categoryContent(String tid, String pg, boolean filter, HashMap<String, String> extend)
            throws Exception {
        JSObject obj = submit(() -> new JSUtils<String>().toObj(ctx, extend)).get();
        return (String) call("category", tid, pg, filter, obj);
    }

    public String detailContent(List<String> ids) throws Exception {
        Object result = call("detail", ids.get(0));
        String text = result == null ? null : result.toString();
        if (text == null || text.isEmpty()) {
            // 详情拿不到时把爬虫实际暴露的方法名带出来：可以区分「没有 detail 方法」和「方法返回空」
            String keys = submit(() -> {
                Object value = ctx.evaluate("Object.keys(globalThis.__JS_SPIDER__ || {}).join(',')");
                return value == null ? "" : value.toString();
            }).get();
            throw new IllegalStateException("detail 返回空（" + (result == null ? "null" : "空字符串") + "），脚本方法：[" + keys + "]");
        }
        return text;
    }

    public String searchContent(String keyword, boolean quick) throws Exception {
        return (String) call("search", keyword, quick);
    }

    public String searchContent(String keyword, boolean quick, String pg) throws Exception {
        return (String) call("search", keyword, quick, pg);
    }

    public String playerContent(String flag, String id, List<String> vipFlags) throws Exception {
        JSArray array = submit(() -> new JSUtils<String>().toArray(ctx, vipFlags)).get();
        return (String) call("play", flag, id, array);
    }

    /** 最近的脚本控制台输出（旧到新），出错时拼到提示里。 */
    public String logsText() {
        synchronized (consoleLogs) {
            return String.join("\n", consoleLogs);
        }
    }

    /** 取消脚本发出的网络请求，切换源 / 退出搜索时调用。 */
    public void cancelByTag() {        Connect.cancelByTag("js_okhttp_tag");
    }

    public void destroy() {
        try {
            executor.execute(() -> {
                try {
                    if (ctx != null) ctx.destroy();
                } catch (Throwable e) {
                    LOG.e(e);
                }
                executor.shutdown();
            });
        } catch (Throwable e) {
            executor.shutdownNow();
        }
    }

    private static final String SPIDER_STRING_CODE = "import * as spider from '%s'\n\n" +
            "if (!globalThis.__JS_SPIDER__) {\n" +
            "    if (spider.__jsEvalReturn) {\n" +
            "        globalThis.req = http\n" +
            "        globalThis.__JS_SPIDER__ = spider.__jsEvalReturn()\n" +
            "        globalThis.__JS_SPIDER__.is_cat = true\n" +
            "    } else if (spider.default) {\n" +
            "        globalThis.__JS_SPIDER__ = typeof spider.default === 'function' ? spider.default() : spider.default\n" +
            "    }\n" +
            "}";

    private void initializeJS() throws Exception {
        submit(() -> {
            createCtx();
            String content = FileUtils.loadModule(api);
            if (TextUtils.isEmpty(content)) {
                throw new IllegalStateException("JS 源内容为空：" + api);
            }
            if (content.startsWith("//bb")) {
                cat = true;
                byte[] bytes = Base64.decode(content.replace("//bb", ""), 0);
                ctx.execute(byteFF(bytes), key + ".js");
                ctx.evaluateModule(
                        String.format(SPIDER_STRING_CODE, key + ".js")
                                + "globalThis." + key + " = __JS_SPIDER__;",
                        "tv_box_root.js");
            } else {
                if (content.contains("__JS_SPIDER__")) {
                    content = content.replaceAll("__JS_SPIDER__\\s*=", "export default ");
                }
                if (content.contains("__jsEvalReturn") && !content.contains("export default")) {
                    cat = true;
                }
                ctx.evaluateModule(content, api);
                ctx.evaluateModule(
                        String.format(SPIDER_STRING_CODE, api)
                                + "globalThis." + key + " = __JS_SPIDER__;",
                        "tv_box_root.js");
            }
            jsObject = (JSObject) ctx.get(ctx.getGlobalObject(), key);
            return null;
        }).get();
    }

    /** `//bb` 前缀的字节码前面多了一段标记，去掉后再交给 QuickJS。 */
    public static byte[] byteFF(byte[] bytes) {
        if (bytes.length <= 5) return bytes;
        byte[] result = new byte[bytes.length - 4];
        result[0] = 1;
        System.arraycopy(bytes, 5, result, 1, bytes.length - 5);
        return result;
    }

    private void createCtx() {
        ctx = QuickJSContext.create();
        ctx.setModuleLoader(new QuickJSContext.BytecodeModuleLoader() {
            @Override
            public byte[] getModuleBytecode(String moduleName) {
                String source = FileUtils.loadModule(moduleName);
                if (TextUtils.isEmpty(source)) return null;
                if (source.startsWith("//DRPY")) {
                    return Base64.decode(source.replace("//DRPY", ""), Base64.URL_SAFE);
                }
                if (source.startsWith("//bb")) {
                    return byteFF(Base64.decode(source.replace("//bb", ""), 0));
                }
                return ctx.compileModule(source, moduleName);
            }

            @Override
            public String moduleNormalizeName(String moduleBaseName, String moduleName) {
                return UriUtil.resolve(moduleBaseName, moduleName);
            }
        });
        ctx.setConsole(s -> {
            LOG.i("QuJs " + s);
            synchronized (consoleLogs) {
                consoleLogs.addLast(s);
                if (consoleLogs.size() > 60) consoleLogs.removeFirst();
            }
        });

        ctx.getGlobalObject().bind(new Global(executor));

        JSObject local = ctx.createJSObject();
        ctx.getGlobalObject().set("local", local);
        local.bind(new local());

        String net = FileUtils.loadModule("net.js");
        if (!TextUtils.isEmpty(net)) ctx.evaluate(net);
    }
}
