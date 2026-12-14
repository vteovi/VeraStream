package com.github.tvbox.osc.util.js;

import android.util.Base64;

import com.whl.quickjs.wrapper.JSArray;
import com.whl.quickjs.wrapper.JSObject;
import com.whl.quickjs.wrapper.JSUtils;
import com.whl.quickjs.wrapper.QuickJSContext;

import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.Call;
import okhttp3.ConnectionSpec;
import okhttp3.FormBody;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * drpy 的 `_http` 实现：把 JS 传下来的请求参数转成 OkHttp 请求。
 *
 * 与原版一致使用同步 `execute()`，异步回调由 {@link Global} 调度。
 */
public class Connect {

    /**
     * 与 App 主网络层、TVBox 对齐：放行自签 / 过期 / 域名不匹配证书，并允许老 TLS。
     * IPTV、m3u 播放列表这类站点大量使用裸 IP + 自签证书，不放行会直接握手失败，
     * 脚本里 `req(...)['content']` 拿到空串，详情就一条线路都拼不出来。
     */
    private static final OkHttpClient BASE = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .sslSocketFactory(UnsafeSsl.SOCKET_FACTORY, UnsafeSsl.TRUST_MANAGER)
            .hostnameVerifier((hostname, session) -> true)
            .connectionSpecs(
                    Arrays.asList(
                            ConnectionSpec.MODERN_TLS,
                            ConnectionSpec.COMPATIBLE_TLS,
                            ConnectionSpec.CLEARTEXT))
            .build();

    public static Call to(String url, Req req) {
        // 与 TVBox 一致：按脚本给的超时设置连接/读写，不设总超时。
        // 用 callTimeout 卡总时长时，体积大的 m3u 列表容易下到一半被中断，同样是空内容。
        OkHttpClient client = BASE.newBuilder()
                .followRedirects(req.isRedirect())
                .followSslRedirects(req.isRedirect())
                .connectTimeout(req.getTimeout(), TimeUnit.MILLISECONDS)
                .readTimeout(req.getTimeout(), TimeUnit.MILLISECONDS)
                .writeTimeout(req.getTimeout(), TimeUnit.MILLISECONDS)
                .build();
        return client.newCall(getRequest(url, req, Headers.of(req.getHeader())));
    }

    /** 只用于用户自行添加的视频源，不做敏感数据传输，等价于 App 侧的 UnsafeSsl。 */
    private static final class UnsafeSsl {
        static final X509TrustManager TRUST_MANAGER = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) {}

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) {}

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };

        static final SSLSocketFactory SOCKET_FACTORY;

        static {
            try {
                SSLContext context = SSLContext.getInstance("TLS");
                context.init(null, new TrustManager[]{TRUST_MANAGER}, null);
                SOCKET_FACTORY = context.getSocketFactory();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public static JSObject success(QuickJSContext ctx, Req req, Response res) {
        try {
            JSObject jsObject = ctx.createJSObject();
            JSObject jsHeader = ctx.createJSObject();
            setHeader(ctx, res, jsHeader);
            jsObject.set("headers", jsHeader);
            ResponseBody body = res.body();
            byte[] bytes = body == null ? new byte[0] : body.bytes();
            if (req.getBuffer() == 0) jsObject.set("content", new String(bytes, req.getCharset()));
            if (req.getBuffer() == 1) {
                JSArray array = ctx.createJSArray();
                for (byte aByte : bytes) array.push((int) aByte);
                jsObject.set("content", array);
            }
            if (req.getBuffer() == 2) {
                jsObject.set("content", Base64.encodeToString(bytes, Base64.DEFAULT));
            }
            return jsObject;
        } catch (Exception e) {
            return error(ctx);
        }
    }

    public static JSObject error(QuickJSContext ctx) {
        JSObject jsObject = ctx.createJSObject();
        JSObject jsHeader = ctx.createJSObject();
        jsObject.set("headers", jsHeader);
        jsObject.set("content", "");
        return jsObject;
    }

    private static Request getRequest(String url, Req req, Headers headers) {
        if (req.getMethod().equalsIgnoreCase("post")) {
            return new Request.Builder()
                    .url(url)
                    .tag("js_okhttp_tag")
                    .headers(headers)
                    .post(getPostBody(req, headers.get("Content-Type")))
                    .build();
        } else if (req.getMethod().equalsIgnoreCase("header")) {
            return new Request.Builder().url(url).tag("js_okhttp_tag").headers(headers).head().build();
        } else {
            return new Request.Builder().url(url).tag("js_okhttp_tag").headers(headers).get().build();
        }
    }

    private static RequestBody getPostBody(Req req, String contentType) {
        if (req.getData() != null && req.getPostType().equals("json")) return getJsonBody(req);
        if (req.getData() != null && req.getPostType().equals("form")) return getFormBody(req);
        if (req.getData() != null && req.getPostType().equals("form-data")) return getFormDataBody(req);
        if (req.getBody() != null && contentType != null) {
            return RequestBody.create(MediaType.get(contentType), req.getBody());
        }
        return RequestBody.create(null, "");
    }

    private static RequestBody getJsonBody(Req req) {
        return RequestBody.create(MediaType.get("application/json"), req.getData().toString());
    }

    private static RequestBody getFormBody(Req req) {
        FormBody.Builder formBody = new FormBody.Builder();
        Map<String, String> params = Json.toMap(req.getData());
        for (String key : params.keySet()) formBody.add(key, params.get(key));
        return formBody.build();
    }

    private static RequestBody getFormDataBody(Req req) {
        String boundary = "--dio-boundary-" + new Random().nextInt(42949) + "" + new Random().nextInt(67296);
        MultipartBody.Builder builder = new MultipartBody.Builder(boundary).setType(MultipartBody.FORM);
        Map<String, String> params = Json.toMap(req.getData());
        for (String key : params.keySet()) builder.addFormDataPart(key, params.get(key));
        return builder.build();
    }

    private static void setHeader(QuickJSContext ctx, Response res, JSObject object) {
        for (Map.Entry<String, List<String>> entry : res.headers().toMultimap().entrySet()) {
            if (entry.getValue().size() == 1) object.set(entry.getKey(), entry.getValue().get(0));
            if (entry.getValue().size() >= 2) {
                object.set(entry.getKey(), new JSUtils<String>().toArray(ctx, entry.getValue()));
            }
        }
    }

    /** 取消所有挂在这个 tag 上的请求，用于切换源 / 退出搜索时。 */
    public static void cancelByTag(Object tag) {
        try {
            for (Call call : BASE.dispatcher().queuedCalls()) {
                if (tag.equals(call.request().tag())) call.cancel();
            }
            for (Call call : BASE.dispatcher().runningCalls()) {
                if (tag.equals(call.request().tag())) call.cancel();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }
}
