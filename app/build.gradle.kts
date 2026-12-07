plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.aitv.launcher"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.aitv.launcher"
        minSdk = 26
        targetSdk = 28
        versionCode = 28
        versionName = "2.1.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            applicationIdSuffix = ""
        }
        create("tvapp") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".tvapp"
            versionNameSuffix = "-tvapp"
            matchingFallbacks += listOf("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf("-Xjvm-default=all")
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    // 离线语音模型只随包装机，首次启动会拷到私有目录，所以允许常规压缩以缩小安装包
    androidResources {
        noCompress += listOf("README")
    }

    // 电视和手机都只有 ARM 架构，去掉 x86 / x86_64 两份 so，安装包小一半
    defaultConfig {
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }
}

dependencies {
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.media3:media3-exoplayer:1.4.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.4.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.4.1")
    implementation("androidx.media3:media3-ui:1.4.1")
    implementation("androidx.exifinterface:exifinterface:1.3.7")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.nanohttpd:nanohttpd:2.3.1")
    implementation("com.google.zxing:core:3.5.2")
    // 离线中文语音识别（电视没有系统语音识别时用它，不依赖网络和 Key）
    implementation("com.alphacephei:vosk-android:0.3.47")
}















