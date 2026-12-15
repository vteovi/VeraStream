package com.github.tvbox.osc.util.js;

import android.content.Context;
import android.text.TextUtils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * drpy 运行时的模块加载器：把 assets 里的内置库（net.js / cat.js …）
 * 与远程 `.js` / `.json` 配置统一读成字符串，交给 QuickJS 编译执行。
 */
public final class FileUtils {

    /** 只有这些扩展名才需要联网下载；带查询串的也算。 */
    private static final Pattern URLJOIN =
            Pattern.compile("^https?://.*\\.(js|txt|json|m3u)(\\?.*)?$", Pattern.CASE_INSENSITIVE);

    private static final long CACHE_TTL_MS = 7 * 24 * 60 * 60 * 1000L;
    private static final OkHttpClient CLIENT = new OkHttpClient();

    private static Context app;

    /** 大体积内置库（cheerio / crypto-js）的字节码缓存，省掉每次加载的重复编译。 */
    private static final java.util.Map<String, byte[]> BYTECODE = new java.util.concurrent.ConcurrentHashMap<>();

    private FileUtils() {
    }

    static void setCacheByte(String key, byte[] bytes) {
        if (key == null || bytes == null || bytes.length == 0) return;
        BYTECODE.put(key, bytes);
    }

    static byte[] getCacheByte(String key) {
        return key == null ? null : BYTECODE.get(key);
    }

    public static void init(Context context) {
        if (context != null) app = context.getApplicationContext();
        // JS 源依赖本地 HTTP 服务（代理、file:// 脚本），初始化运行时顺手把它拉起来
        if (app != null) LocalProxyServer.ensureStarted(app);
    }

    static Context app() {
        Context context = app;
        if (context == null) throw new IllegalStateException("JS 运行时尚未初始化");
        return context;
    }

    public static String loadModule(String name) {
        if (TextUtils.isEmpty(name)) return "";
        try {
            // 内置库统一收敛到 assets/js/lib 下的固定文件名，模块名才能对得上
            if (name.endsWith("ali.js")) {
                name = "ali.js";
            } else if (name.endsWith("ali_api.js")) {
                name = "ali_api.js";
            } else if (name.contains("similarity.js")) {
                name = "similarity.js";
            } else if (name.contains("gbk.js")) {
                name = "gbk.js";
            } else if (name.contains("模板.js")) {
                name = "模板.js";
            } else if (name.contains("cat.js")) {
                name = "cat.js";
            }
            Matcher matcher = URLJOIN.matcher(name);
            if (matcher.find()) return get(name);
            if (name.startsWith("assets://")) return asset(name.substring(9));
            if (isAsset(name, "js/lib")) return asset("js/lib/" + name);
            // 本地脚本：统一交给内置的本地服务读盘（与 TVBox 的 /file/ 一致），
            // 这样 file:// 与 clan:// 两种写法都能走到同一处
            String base = LocalProxyServer.address(true);
            if (name.startsWith("file://")) {
                return get(base + "file/" + name.replace("file:///", "").replace("file://", ""));
            }
            if (name.startsWith("clan://localhost/")) {
                return get(base + "file/" + name.replace("clan://localhost/", ""));
            }
            if (name.startsWith("clan://")) {
                String rest = name.substring("clan://".length());
                int slash = rest.indexOf('/');
                if (slash > 0) {
                    return get("http://" + rest.substring(0, slash) + "/file/" + rest.substring(slash + 1));
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return "";
    }

    private static boolean isAsset(String name, String path) {
        try {
            String[] files = app().getAssets().list(path);
            if (files == null) return false;
            for (String file : files) {
                if (file.equals(name.trim())) return true;
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return false;
    }

    private static String asset(String path) {
        try (InputStream input = app().getAssets().open(path)) {
            return new String(readAll(input), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static String get(String url) {
        File cache = new File(cacheDir(), MD5.encode(url) + ".js");
        if (cache.exists() && cache.length() > 0
                && System.currentTimeMillis() - cache.lastModified() < CACHE_TTL_MS) {
            String cached = readFile(cache);
            if (!TextUtils.isEmpty(cached)) return cached;
        }
        try {
            Request request = new Request.Builder()
                    .url(url)
                    .header("User-Agent", "okhttp/4.12")
                    .build();
            try (Response response = CLIENT.newCall(request).execute()) {
                ResponseBody body = response.body();
                String text = body == null ? "" : body.string();
                if (!TextUtils.isEmpty(text)) writeFile(cache, text);
                return text;
            }
        } catch (Exception e) {
            LOG.e(e);
            // 网络失败时退回旧缓存，总比整个源起不来强
            return readFile(cache);
        }
    }

    private static File cacheDir() {
        File dir = new File(app().getCacheDir(), "js_modules");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String readFile(File file) {
        if (!file.exists() || file.length() <= 0) return "";
        try (InputStream input = new FileInputStream(file)) {
            return new String(readAll(input), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private static void writeFile(File file, String text) {
        try {
            File temp = new File(file.getParentFile(), file.getName() + ".part");
            try (FileOutputStream output = new FileOutputStream(temp)) {
                output.write(text.getBytes("UTF-8"));
            }
            if (file.exists() && !file.delete()) return;
            if (!temp.renameTo(file)) {
                try (FileOutputStream output = new FileOutputStream(file)) {
                    output.write(text.getBytes("UTF-8"));
                }
                if (!temp.delete()) temp.deleteOnExit();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    private static byte[] readAll(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int length;
        while ((length = input.read(buffer)) > 0) output.write(buffer, 0, length);
        return output.toByteArray();
    }
}
