package com.github.catvod.net.interceptor;

import androidx.annotation.NonNull;

import com.github.catvod.Proxy;
import com.github.catvod.net.OkCookieJar;
import com.github.catvod.net.OkHttp;
import com.github.catvod.utils.Util;

import java.io.IOException;
import java.net.URI;

import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;

public class RequestInterceptor implements Interceptor {

    private static final String COOKIE = "Cookie";
    private static final String USER_AGENT = "User-Agent";
    private static final String AUTHORIZATION = "Authorization";

    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        Request request = chain.request();
        URI uri = request.url().uri();
        String url = request.url().toString();
        Request.Builder builder = request.newBuilder();
        OkCookieJar.sync(url, request.header(COOKIE));
        boolean local = url.contains(":" + Proxy.getPort() + "/");
        if (url.contains("+") && local) builder.url(url.replace("+", "%2B"));
        // jar 爬虫自带请求多半不写 UA，很多源的站点白名单只放行 TVBox/浏览器 UA，缺了会直接返回空
        if (request.header(USER_AGENT) == null) {
            String userAgent = OkHttp.userAgent();
            if (!userAgent.isEmpty()) builder.header(USER_AGENT, userAgent);
        }
        if (url.contains("gitcode.net")) builder.header(USER_AGENT, Util.CHROME);
        if (uri.getUserInfo() != null) builder.header(AUTHORIZATION, Util.basic(uri.getUserInfo()));
        return chain.proceed(builder.build());
    }
}
