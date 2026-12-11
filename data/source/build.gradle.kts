plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.verastream.data.source"
    compileSdk = 35

    defaultConfig {
        minSdk = 24
    }

    // full：带 TVBox 爬虫运行时；lite：只支持苹果CMS 采集站，不打包 :thirdparty:catvod
    flavorDimensions += "edition"
    productFlavors {
        create("full") { dimension = "edition" }
        create("lite") { dimension = "edition" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":core:model"))
    implementation(project(":core:common"))
    implementation(project(":core:network"))
    implementation(project(":core:database"))
    implementation(project(":core:datastore"))

    "fullImplementation"(project(":thirdparty:catvod"))
    // Python 源运行时（Chaquopy + CPython），只有完整版打包
    "fullImplementation"(project(":thirdparty:chaquo"))
    // JS 源运行时（QuickJS + drpy），只有完整版打包，Lite 版只支持采集站
    "fullImplementation"(project(":thirdparty:js"))

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
