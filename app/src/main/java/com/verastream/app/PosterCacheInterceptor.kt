package com.verastream.app

import okhttp3.Interceptor
import okhttp3.Response

/**
 * 海报图缓存：不少视频站的图片响应不带 Cache-Control，
 * Coil 的磁盘缓存据此判断为不可缓存，导致每次进页面都重新下载。
 * 这里给缺少缓存头的图片响应补一个有效期：有效期内直接读本地缓存，
 * 过期后重新请求，站点换了海报也能自动更新。
 */
class PosterCacheInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        if (response.header("Cache-Control") != null) return response
        return response.newBuilder()
            .header("Cache-Control", "public, max-age=$MAX_AGE_SECONDS")
            .build()
    }

    private companion object {
        /** 7 天：海报不会频繁更换，过期后自动重新拉取。 */
        const val MAX_AGE_SECONDS = 7 * 24 * 60 * 60L
    }
}
