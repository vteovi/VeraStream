package com.github.tvbox.osc.util.js;

import android.content.Context;
import android.text.TextUtils;
import android.util.Base64;

import com.whl.quickjs.wrapper.JSArray;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.JSUtils;
import com.whl.quickjs.wrapper.QuickJSContext;
import com.whl.quickjs.wrapper.UriUtil;

import java.io.ByteArrayInputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    /** 单次 JS 调用的兜底超时：脚本真写死循环时不要让界面一直转圈。 */
    private static final long CALL_TIMEOUT_SECONDS = 120L;

    private final ExecutorService executor;
    private QuickJSContext ctx;
    private JSObject jsObject;
    private final String key;
    private final String api;
    private boolean cat;

    public JsSpider(Context context, String key, String api) throws Exception {
        FileUtils.init(context);
        this.key = "J" + MD5.encode(key);
        this.api = api;
        this.executor = Executors.newSingleThreadExecutor();
        initializeJS();
        // 脚本里的 proxy 回调要靠本地服务把请求转回来
        LocalProxyServer.register(this.key, this);
    }

    private void submit(Runnable runnable) {
        executor.submit(runnable);
    }

    private <T> Future<T> submit(Callable<T> callable) {
        return executor.submit(callable);
    }

    private Object call(String func, Object... args) throws Exception {
        // 记下最近活跃的脚本：脚本 getProxy() 拼出来的地址不带 siteKey，代理请求靠它定位
        LocalProxyServer.touch(key);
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
        return (String) call("detail", ids.get(0));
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

    /** 脚本是否要求自己嗅探播放地址（对应脚本里的 {@code sniffer: true}）。 */
    public boolean manualVideoCheck() throws Exception {
        Object result = call("sniffer");
        if (result instanceof Boolean) return (Boolean) result;
        return "true".equals(String.valueOf(result));
    }

    /** 脚本自己判断某个地址是不是视频流，用于嗅探时过滤广告 / 图片请求。 */
    public boolean isVideoFormat(String url) throws Exception {
        if (TextUtils.isEmpty(url) || jsObject == null) return false;
        Object result;
        try {
            result = call("isVideo", url);
        } catch (Throwable e) {
            return false;
        }
        if (result instanceof Boolean) return (Boolean) result;
        return "true".equals(String.valueOf(result));
    }

    /**
     * 本地代理请求入口，对应 TVBox 的 {@code proxyLocal}。
     *
     * <p>脚本把需要带 referer / 防盗链的地址写成 {@code getProxy() + "&url=..."}，
     * 播放器和图片库请求到 {@link LocalProxyServer} 后由这里回调脚本的 {@code proxy}。
     *
     * @return {@code [code, contentType, stream, headers]}
     */
    public Object[] proxyLocal(Map<String, String> params) throws Exception {
        if (params == null) return null;
        // js2Proxy 拼出来的地址带 from=catvod，走 catvod 的 proxy(url, header) 语义
        if ("catvod".equals(params.get("from"))) return proxy2(params);
        return submit(() -> proxy1(params)).get(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * 脚本式代理：脚本返回 {@code [code, contentType, body]} 或
     * {@code [code, contentType, body, headers, isBase64]}。
     */
    private Object[] proxy1(Map<String, String> params) {
        try {
            if (jsObject == null) return null;
            com.whl.quickjs.wrapper.JSFunction function = jsObject.getJSFunction("proxy");
            if (function == null) return null;
            JSObject object = new JSUtils<String>().toObj(ctx, params);
            Object raw = function.call(object);
            if (!(raw instanceof JSArray)) return null;
            org.json.JSONArray array = ((JSArray) raw).toJsonArray();
            boolean base64 = array.length() > 4 && array.optInt(4) == 1;
            Object[] result = new Object[4];
            result[0] = array.optInt(0, 200);
            result[1] = array.optString(1, "application/octet-stream");
            result[2] = getStream(array.opt(2), base64);
            if (array.length() > 3) result[3] = parseHeaders(array.opt(3));
            return result;
        } catch (Throwable e) {
            LOG.e(e);
            return null;
        }
    }

    /**
     * catvod 式代理（{@code js2Proxy} 拼出来的地址）：脚本自己拿 url + header，
     * 返回 {@code {code, content, buffer, headers}}。
     */
    private Object[] proxy2(Map<String, String> params) throws Exception {
        String url = params.get("url");
        if (TextUtils.isEmpty(url)) return null;
        String header = params.get("header");
        JSArray array = submit(() -> new JSUtils<String>().toArray(ctx, Arrays.asList(url.split("/"))))
                .get(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        Object object = TextUtils.isEmpty(header) ? null
                : submit(() -> ctx.parse(header)).get(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        String json = (String) call("proxy", array, object);
        if (TextUtils.isEmpty(json)) return null;
        Res res = Res.objectFrom(json);
        Object[] result = new Object[4];
        result[0] = res.getCode();
        result[1] = res.getContentType();
        result[2] = res.getStream();
        result[3] = res.getHeader();
        return result;
    }

    private static Map<String, String> parseHeaders(Object raw) {
        try {
            if (!(raw instanceof org.json.JSONObject)) return null;
            org.json.JSONObject json = (org.json.JSONObject) raw;
            Map<String, String> headers = new HashMap<>();
            java.util.Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                headers.put(key, json.optString(key));
            }
            return headers.isEmpty() ? null : headers;
        } catch (Throwable e) {
            return null;
        }
    }

    /** 脚本代理的 body：可能是字节数组，也可能是字符串 / dataURL。 */
    private static ByteArrayInputStream getStream(Object raw, boolean base64) {
        try {
            if (raw == null || raw == org.json.JSONObject.NULL) {
                return new ByteArrayInputStream(new byte[0]);
            }
            if (raw instanceof org.json.JSONArray) {
                org.json.JSONArray array = (org.json.JSONArray) raw;
                byte[] bytes = new byte[array.length()];
                for (int i = 0; i < array.length(); i++) bytes[i] = (byte) array.optInt(i);
                return new ByteArrayInputStream(bytes);
            }
            String content = String.valueOf(raw);
            if (base64) {
                if (content.contains("base64,")) content = content.split("base64,")[1];
                return new ByteArrayInputStream(Base64.decode(content, Base64.DEFAULT));
            }
            return new ByteArrayInputStream(content.getBytes("UTF-8"));
        } catch (Throwable e) {
            LOG.e(e);
            return new ByteArrayInputStream(new byte[0]);
        }
    }

    /** 取消脚本发出的网络请求，切换源 / 退出搜索时调用。 */
    public void cancelByTag() {
        Connect.cancelByTag("js_okhttp_tag");
    }

    public void destroy() {
        LocalProxyServer.unregister(key);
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
                // cheerio / crypto-js 各几百 KB，每个源都重新编译一次太慢，
                // 编译结果按库名缓存（TVBox 同样做法）
                if (moduleName.contains("cheerio.min.js")) {
                    byte[] cached = FileUtils.getCacheByte("cheerio.min");
                    if (cached != null) return cached;
                    byte[] compiled = ctx.compileModule(source, "cheerio.min.js");
                    FileUtils.setCacheByte("cheerio.min", compiled);
                    return compiled;
                }
                if (moduleName.contains("crypto-js.js")) {
                    byte[] cached = FileUtils.getCacheByte("crypto-js");
                    if (cached != null) return cached;
                    byte[] compiled = ctx.compileModule(source, "crypto-js.js");
                    FileUtils.setCacheByte("crypto-js", compiled);
                    return compiled;
                }
                return ctx.compileModule(source, moduleName);
            }

            @Override
            public String moduleNormalizeName(String moduleBaseName, String moduleName) {
                return UriUtil.resolve(moduleBaseName, moduleName);
            }
        });
        ctx.setConsole(s -> LOG.i("QuJs " + s));

        // 与 TVBox / fongmi 一致：先跑 net.js（顶层是 `let req = ...` 的全局词法声明），
        // 再绑定 Java 侧全局函数。顺序反过来时 net.js 的 let 会和已存在的
        // globalThis.req 属性打架，部分 quickjs 版本直接报重复声明。
        String net = FileUtils.loadModule("net.js");
        if (!TextUtils.isEmpty(net)) {
            ctx.evaluate(net);
        }

        ctx.getGlobalObject().bind(new Global(executor));

        JSObject local = ctx.createJSObject();
        ctx.getGlobalObject().set("local", local);
        local.bind(new local());
    }
}
