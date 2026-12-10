plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.chaquopy)
}

android {
    namespace = "com.verastream.chaquo"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
        // 只带真机常见的两种 ABI，x86 模拟器不支持 Python 源
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

chaquopy {
    defaultConfig {
        version = "3.8"
        pip {
            // 与 FongMi TV 的 Python 源环境保持一致：源大多直接 import 这些包
            install("lxml")
            install("ujson")
            install("pyquery==1.4.3")
            install("cssselect==1.2.0")
            install("requests")
            install("jsonpath")
            install("cachetools")
            install("pycryptodome")
            install("beautifulsoup4")
        }
    }
}

dependencies {
    // Python 源返回的是 TVBox 的 JSON，Java 侧的 Spider 基类也从这里来
    implementation(project(":thirdparty:catvod"))
}
