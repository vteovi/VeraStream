package com.verastream.app

import okhttp3.Interceptor
import okhttp3.Response

/**
 * 海报图缓存：不少视频站的图片响应不带 Cache-Control，或者干脆给 no-store，
 * Coil 的磁盘缓存据此判断为不可缓存，导致每次进页面都重新下载。
 * 这个客户端只用于海报，所以统一改写成固定有效期：有效期内直接读本地缓存。
 */
class PosterCacheInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        // 站点原来的 Pragma / Expires 会和这里冲突，一并去掉
        return response.newBuilder()
            .removeHeader("Pragma")
            .removeHeader("Expires")
            .header("Cache-Control", "public, max-age=$MAX_AGE_SECONDS")
            .build()
    }

    private companion object {
        /** 7 天：海报不会频繁更换，过期后自动重新拉取。 */
        const val MAX_AGE_SECONDS = 7 * 24 * 60 * 60L
    }
}
