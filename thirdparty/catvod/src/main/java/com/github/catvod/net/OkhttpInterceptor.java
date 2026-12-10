package com.github.catvod.net;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;
import okio.Okio;

/**
 * 与 TVBoxOS-Mobile 同名的拦截器，保留类名与构造方式，jar 里若反射/引用到这个类不会缺类。
 *
 * <p>宿主 OkHttp 实际装的是 {@code net.interceptor.RequestInterceptor}（补 UA/鉴权/cookie）
 * 与 {@code net.interceptor.ResponseInterceptor}（deflate 解压），能力是这里的超集，
 * 所以这个类只作为兼容入口存在，不再重复挂进 OkHttpClient 链路。</p>
 */
public class OkhttpInterceptor implements Interceptor {

    private static final String USER_AGENT = "User-Agent";
    private static final String CONTENT_ENCODING = "Content-Encoding";

    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        Request request = chain.request();
        if (request.header(USER_AGENT) == null) request = request.newBuilder().header(USER_AGENT, userAgent()).build();
        Response response = chain.proceed(request);
        String encoding = response.header(CONTENT_ENCODING);
        if (response.body() == null || encoding == null || !encoding.equals("deflate")) return response;
        InflaterInputStream is = new InflaterInputStream(response.body().byteStream(), new Inflater(true));
        return response.newBuilder().headers(response.headers()).body(new ResponseBody() {
            @Nullable
            @Override
            public MediaType contentType() {
                return response.body().contentType();
            }

            @Override
            public long contentLength() {
                return response.body().contentLength();
            }

            @NonNull
            @Override
            public BufferedSource source() {
                return Okio.buffer(Okio.source(is));
            }
        }).build();
    }

    private static String userAgent() {
        return com.github.catvod.utils.Util.CHROME;
    }
}
