plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    // Ztools 工具栏（Compose 界面）用的编译器插件
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
}

android {
    namespace = "com.lancast.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lancast.app"
        minSdk = 29            // AudioPlaybackCapture(无损采集系统声音) 需要 Android 10+
        targetSdk = 34
        versionCode = 7
        versionName = "5.0"
    }
    buildTypes {
        release {
            isMinifyEnabled = false
        }
        debug {
            // 工具栏（Compose 界面）在可调试包里会被系统关掉性能优化，滑动明显卡顿；
            // 设置页是原生 View，不受这个影响，所以两边手感差很多。
            // 关掉可调试标记后系统按正式版方式优化，签名仍是原来的调试证书，能直接覆盖安装。
            isDebuggable = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("com.airbnb.android:lottie:6.4.1")                  // v17.2 Lottie 动效（GitHub airbnb/lottie-android 官方库）
    implementation("androidx.appcompat:appcompat:1.7.0")               // LottieAnimationView 的父类 AppCompatImageView 在此包里
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")   // 扫码（自带取景界面，不依赖 Google 服务）
    implementation("com.google.zxing:core:3.5.3")                    // 生成二维码
    implementation("com.google.mlkit:barcode-scanning:17.3.0")       // v17.10 图片扫描主引擎换 ML Kit（自带离线模型，不依赖 Play 服务；对微信压缩糊图最耐受，业内扫码标配）
    // 瞬浏视界（内置浏览器）的播放器：Media3 ExoPlayer（只引核心 + HLS + DASH，播放界面是代码写的）
    val media3 = "1.5.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-exoplayer-dash:$media3")
    implementation("androidx.annotation:annotation-experimental:1.4.1")

    // ── Ztools 工具栏（Compose）──
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.animation:animation")   // v16 动效：AnimatedContent / fadeIn 等（版本由 compose-bom 统一管）
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-savedstate:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    // 二维码扫码：CameraX
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("com.google.guava:listenablefuture:1.0")
    // 视图解析：图片加载 + 网络
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    // 图片主题色
    implementation("androidx.palette:palette-ktx:1.0.0")
}
