plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.github.tvbox.osc.util.js"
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
    api(project(":thirdparty:quickjs"))
    api(libs.okhttp)
    api(libs.gson)
    implementation(libs.jsoup)
    implementation(libs.androidx.annotation)
    // JS 源的本地代理服务（getProxy / proxy 回调 / file:// 脚本加载）
    api(libs.nanohttpd)
}
