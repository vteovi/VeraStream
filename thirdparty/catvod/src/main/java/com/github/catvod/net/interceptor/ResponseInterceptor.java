package com.github.catvod.net.interceptor;

import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.github.catvod.utils.Util;

import java.io.IOException;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import okhttp3.Interceptor;
import okhttp3.MediaType;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.BufferedSource;
import okio.Okio;

public class ResponseInterceptor implements Interceptor {

    private static final String LOCATION = "Location";
    private static final String CONTENT_ENCODING = "Content-Encoding";
    private static final String AUTHORIZATION = "Authorization";

    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        Response response = chain.proceed(chain.request());
        String location = response.header(LOCATION);
        String encoding = response.header(CONTENT_ENCODING);
        if (response.isRedirect() && location != null) checkAuth(response, location);
        if (response.body() != null && "deflate".equals(encoding)) return deflate(response);
        return response;
    }

    private void checkAuth(Response response, String location) {
        try {
            Uri uri = Uri.parse(location);
            if (uri.getUserInfo() == null) return;
            response.header(AUTHORIZATION, Util.basic(uri.getUserInfo()));
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private Response deflate(Response response) {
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
}
