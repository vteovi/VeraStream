package com.github.tvbox.osc.util.js;

import android.content.Context;
import android.text.TextUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import fi.iki.elonen.NanoHTTPD;

/**
 * JS 源依赖的本地 HTTP 服务，对应 TVBox 的 {@code ControlManager}。
 *
 * <p>TVBox 里 JS 源的三大能力都挂在这个服务上，缺了它脚本本身能跑、但结果用不了：
 * <ol>
 *   <li>{@code getProxy()} / {@code js2Proxy()} 给出的代理地址（图片防盗链、接口中转、
 *       播放地址需要带 referer 的情况）；</li>
 *   <li>脚本的 {@code proxy(params)} 回调（{@link JsSpider#proxyLocal}）；</li>
 *   <li>{@code file://} / {@code clan://} 形式加载本地脚本。</li>
 * </ol>
 *
 * <p>端口固定沿用 TVBox 的 9978，被占用时顺延，真实端口通过 {@link #address(boolean)} 对外暴露。
 */
public class LocalProxyServer extends NanoHTTPD {

    /** 与 TVBox 保持一致的默认端口，少数脚本会把它写死。 */
    private static final int DEFAULT_PORT = 9978;
    private static final int[] FALLBACK_PORTS = {9979, 10078, 10079};

    private static volatile LocalProxyServer instance;
    private static volatile int port = DEFAULT_PORT;

    /** siteKey → 脚本实例。脚本里的 siteKey 就是 JsSpider 的内部 key。 */
    private static final Map<String, JsSpider> SPIDERS = new ConcurrentHashMap<>();

    /** 最近一次参与取数据的脚本，代理请求没带 siteKey 时靠它定位。 */
    private static volatile String recentKey = "";

    private LocalProxyServer(int port) {
        super(port);
    }

    public static void register(String key, JsSpider spider) {
        if (TextUtils.isEmpty(key) || spider == null) return;
        SPIDERS.put(key, spider);
    }

    /** 脚本每次被调用（列表 / 详情 / 播放）都记一下，代理请求靠它找实例。 */
    public static void touch(String key) {
        if (!TextUtils.isEmpty(key)) recentKey = key;
    }

    public static void unregister(String key) {
        if (TextUtils.isEmpty(key)) return;
        SPIDERS.remove(key);
        if (key.equals(recentKey)) recentKey = "";
    }

    private static JsSpider find(String key) {
        if (TextUtils.isEmpty(key)) return null;
        return SPIDERS.get(key);
    }

    /**
     * 惰性启动。JS 运行时初始化（{@link FileUtils#init}）时就会调用，
     * 因此脚本执行前服务一定已经在听。
     */
    public static synchronized void ensureStarted(Context context) {
        if (instance != null && instance.isAlive()) return;
        try {
            LocalProxyServer server = new LocalProxyServer(DEFAULT_PORT);
            server.start(SOCKET_READ_TIMEOUT, true);
            instance = server;
            port = DEFAULT_PORT;
            LOG.i("JS 本地代理已启动：http://127.0.0.1:" + port);
            return;
        } catch (Throwable e) {
            LOG.e(e);
        }
        for (int candidate : FALLBACK_PORTS) {
            try {
                LocalProxyServer server = new LocalProxyServer(candidate);
                server.start(SOCKET_READ_TIMEOUT, true);
                instance = server;
                port = candidate;
                LOG.i("JS 本地代理改用端口 " + port);
                return;
            } catch (Throwable e) {
                LOG.e(e);
            }
        }
        LOG.i("JS 本地代理启动失败，依赖代理的 JS 源将不可用");
    }

    /** 给脚本用的基址，形如 {@code http://127.0.0.1:9978/}。 */
    public static String address(boolean local) {
        String host = local ? "127.0.0.1" : lanIp();
        return "http://" + host + ":" + port + "/";
    }

    /** 局域网地址：同网段的电视盒子/手机访问时用。拿不到就退回本机地址。 */
    private static String lanIp() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces != null && interfaces.hasMoreElements()) {
                NetworkInterface nif = interfaces.nextElement();
                if (nif.isLoopback() || !nif.isUp()) continue;
                Enumeration<InetAddress> addresses = nif.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    InetAddress address = addresses.nextElement();
                    if (address instanceof Inet4Address && !address.isLoopbackAddress()) {
                        String host = address.getHostAddress();
                        if (!TextUtils.isEmpty(host)) return host;
                    }
                }
            }
        } catch (Throwable e) {
            LOG.e(e);
        }
        return "127.0.0.1";
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        if (TextUtils.isEmpty(uri)) uri = "/";
        if (session.getMethod() == Method.POST) {
            try {
                Map<String, String> files = new java.util.HashMap<>();
                session.parseBody(files);
            } catch (Throwable ignored) {
            }
        }
        if (uri.startsWith("/file/")) {
            return serveFile(uri.substring("/file/".length()));
        }
        if (uri.endsWith("/proxy") || "/".equals(uri)) {
            return serveProxy(session.getParms());
        }
        return text(Response.Status.NOT_FOUND, "unknown uri: " + uri);
    }

    private Response serveProxy(Map<String, String> params) {
        String siteKey = params == null ? null : params.get("siteKey");
        // 脚本里的 getProxy() 只带 do=js，没有 siteKey，所以按「指定 key → 最近用过的源 →
        // 所有已加载的源」顺序逐个试，与 TVBox 的 JsLoader.proxyInvoke 一致
        java.util.List<JsSpider> candidates = new java.util.ArrayList<>();
        JsSpider direct = find(siteKey);
        if (direct != null) candidates.add(direct);
        JsSpider recent = find(recentKey);
        if (recent != null && recent != direct) candidates.add(recent);
        for (JsSpider spider : SPIDERS.values()) {
            if (!candidates.contains(spider)) candidates.add(spider);
        }
        if (candidates.isEmpty()) {
            return text(Response.Status.NOT_FOUND, "no js source loaded");
        }
        for (JsSpider spider : candidates) {
            try {
                Object[] result = spider.proxyLocal(params);
                if (result != null) return buildProxyResponse(result);
            } catch (Throwable e) {
                LOG.e(e);
            }
        }
        return text(Response.Status.NOT_FOUND,
                "proxy not handled: " + (params == null ? "" : params.get("url")));
    }

    private Response buildProxyResponse(Object[] result) {
        int code = result[0] instanceof Number ? ((Number) result[0]).intValue() : 200;
        Response.Status status = Response.Status.lookup(code);
        if (status == null) status = Response.Status.OK;
        String contentType = result.length > 1 && result[1] != null
                ? String.valueOf(result[1]) : "application/octet-stream";
        InputStream stream = result.length > 2 && result[2] instanceof InputStream
                ? (InputStream) result[2] : null;
        if (stream == null) return text(status, "empty body");
        Response response = newChunkedResponse(status, contentType, stream);
        if (result.length > 3 && result[3] instanceof Map) {
            // 脚本给的 headers 里可能带 Content-Encoding，交给播放器自己处理
            for (Object entry : ((Map<?, ?>) result[3]).entrySet()) {
                Map.Entry<?, ?> item = (Map.Entry<?, ?>) entry;
                if (item.getKey() == null || item.getValue() == null) continue;
                response.addHeader(String.valueOf(item.getKey()), String.valueOf(item.getValue()));
            }
        }
        // 本地服务不做缓存，避免源换线路后还命中旧流
        response.addHeader("Cache-Control", "no-store");
        return response;
    }

    /** {@code file://} / {@code clan://} 形式的脚本走这里读本地文件。 */
    private Response serveFile(String path) {
        if (TextUtils.isEmpty(path) || path.contains("..")) {
            return text(Response.Status.FORBIDDEN, "bad path");
        }
        File file = new File(path.startsWith("/") ? path : "/" + path);
        if (!file.isFile() || !file.canRead()) {
            return text(Response.Status.NOT_FOUND, "no such file");
        }
        try {
            return newFixedLengthResponse(Response.Status.OK, mimeOf(file.getName()),
                    new FileInputStream(file), file.length());
        } catch (Throwable e) {
            LOG.e(e);
            return text(Response.Status.INTERNAL_ERROR, String.valueOf(e.getMessage()));
        }
    }

    private static String mimeOf(String name) {
        String lower = name.toLowerCase();
        if (lower.endsWith(".js")) return "application/javascript; charset=utf-8";
        if (lower.endsWith(".json")) return "application/json; charset=utf-8";
        if (lower.endsWith(".txt") || lower.endsWith(".m3u")) return "text/plain; charset=utf-8";
        return "application/octet-stream";
    }

    private static Response text(Response.IStatus status, String body) {
        return newFixedLengthResponse(status, "text/plain; charset=utf-8", body == null ? "" : body);
    }
}
