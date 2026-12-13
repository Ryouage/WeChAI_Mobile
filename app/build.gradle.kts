plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.wechatai.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.wechatai.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 32
        versionName = "1.8.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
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
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
    testOptions {
        unitTests.isIncludeAndroidResources = false
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")
    implementation("androidx.lifecycle:lifecycle-service:2.8.6")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // 纯 JVM 真实 SQLite（约 14MB）：让 C4.2 的 v1→v2 迁移在真实 SQLite 上执行并断言旧数据保留，
    // 替代 151MB 的 Robolectric android-all（见 docs/06 §17.6）
    testImplementation("org.xerial:sqlite-jdbc:3.46.1.3")

    // Instrumented 测试（2026-12-04，审查报告测试缺口第 2 条）：真机 MediaCodec 路径
    // （VoiceWav.decodeMp3ToPcm 只能在真实设备上验证，JVM 单测无法覆盖）
    androidTestImplementation("androidx.test:runner:1.5.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("junit:junit:4.13.2")
}
// 把仓库根目录的插件打包进 APK assets，供「一键部署」使用
val syncPluginAssets by tasks.registering(Copy::class) {
    from(rootProject.file("plugin/WeChatAI"))
    into(layout.projectDirectory.dir("src/main/assets/waplugin/WeChatAI"))
}
tasks.named("preBuild") { dependsOn(syncPluginAssets) }