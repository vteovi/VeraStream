plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.github.catvod.crawler"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = false
    }
}

dependencies {
    // TVBox 的 csp_ 爬虫 jar 是按这些类的签名编译的，版本与包名都不能换
    api(libs.okhttp)
    api(libs.okhttp.dnsoverhttps)
    api(libs.okhttp.logging)
    api(libs.gson)
    api(libs.androidx.collection)
    api(libs.androidx.annotation)
    api(libs.juniversalchardet)
    api(libs.nanohttpd)
}
