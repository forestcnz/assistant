// app 模块：雕雕快跑（应用变速）
// AGP 9 使用内置 Kotlin 编译（无需独立 kotlin-android 插件）
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.forest.android.speedrun"
    // core-ktx 1.19.1 与 compose-ui 1.12.1 的 aar-metadata 要求 minCompileSdk=37
    compileSdk = 37

    defaultConfig {
        applicationId = "com.forest.android.speedrun"
        // 支持 Android 10+（API 29）。代码中 Process.waitFor(timeout)、Notification.Builder(channel)、
        // File.toPath() 等均要求 API 26+，与 24 不一致；定为 29 可避免低版本运行时崩溃。
        minSdk = 29
        targetSdk = 37
        versionCode = providers.gradleProperty("appVersionCode").orElse("1").get().toInt()
        versionName = providers.gradleProperty("appVersionName").orElse("0.1.0").get()
    }

    // 正式签名密钥不入库（仓库是公开的）。CI 由 workflow 从 RELEASE_KEYSTORE_BASE64 解码成文件，
    // 再通过 RELEASE_KEYSTORE_PATH / RELEASE_KEYSTORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD 传入；
    // 本地没有这些变量时回退到 debug 签名，保证任何环境都能产出可安装的 APK
    val releaseKeystorePath = providers.environmentVariable("RELEASE_KEYSTORE_PATH").orNull
    signingConfigs {
        if (!releaseKeystorePath.isNullOrBlank()) {
            create("release") {
                storeFile = file(releaseKeystorePath)
                storePassword = providers.environmentVariable("RELEASE_KEYSTORE_PASSWORD").orNull
                keyAlias = providers.environmentVariable("RELEASE_KEY_ALIAS").orNull
                keyPassword = providers.environmentVariable("RELEASE_KEY_PASSWORD").orNull
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = if (releaseKeystorePath.isNullOrBlank()) {
                signingConfigs.getByName("debug")
            } else {
                signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    sourceSets.getByName("main").assets.directories.add(layout.buildDirectory.dir("generated/speedAssets").get().asFile.absolutePath)
}

// Payload code is built independently so its DEX can be embedded in a selected APK.
// Network artifacts are pinned by SHA-256 in tooling/speed-runtime/payload-lock.json.
val speedTooling = rootProject.file("tooling/speed-runtime")
val speedAssets = layout.buildDirectory.dir("generated/speedAssets")
val installSpeedTools = tasks.register<Exec>("installSpeedTools") {
    workingDir(speedTooling)
    commandLine(if (System.getProperty("os.name").startsWith("Windows")) "npm.cmd" else "npm", "ci", "--no-audit", "--no-fund")
    inputs.files(speedTooling.resolve("package.json"), speedTooling.resolve("package-lock.json"))
    outputs.dir(speedTooling.resolve("node_modules"))
}
val prepareSpeedPayload = tasks.register<Exec>("prepareSpeedPayload") {
    dependsOn(":speed-runtime:assembleDebug", installSpeedTools)
    val runtimeApk = rootProject.file("speed-runtime/build/outputs/apk/debug/speed-runtime-debug.apk")
    inputs.file(runtimeApk)
    inputs.files(speedTooling.resolve("prepare.py"), speedTooling.resolve("payload-lock.json"), speedTooling.resolve("THIRD_PARTY_NOTICES.md"))
    inputs.files(speedTooling.resolve("FRIDA-COPYING.txt"), speedTooling.resolve("LGPL-2.0.txt"), speedTooling.resolve("package-lock.json"))
    outputs.dir(speedAssets.map { it.dir("speed-runtime/gadget") })
    outputs.file(speedAssets.map { it.file("speed-runtime/runtime.dex") })
    outputs.file(speedAssets.map { it.file("speed-runtime/THIRD_PARTY_NOTICES.md") })
    outputs.dir(speedAssets.map { it.dir("speed-runtime/licenses") })
    val python = providers.environmentVariable("SPEED_PYTHON").orElse(if (System.getProperty("os.name").startsWith("Windows")) "py" else "python3")
    commandLine(python.get(), speedTooling.resolve("prepare.py"), speedAssets.get().asFile, runtimeApk, rootProject.file("build/speed-downloads"))
}
val bundleSpeedHook = tasks.register<Exec>("bundleSpeedHook") {
    dependsOn(installSpeedTools)
    workingDir(speedTooling)
    inputs.files(speedTooling.resolve("hook.js"), speedTooling.resolve("clock.mjs"), speedTooling.resolve("build.mjs"), speedTooling.resolve("package-lock.json"))
    outputs.file(speedAssets.map { it.file("speed-runtime/hook.js") })
    commandLine("node", speedTooling.resolve("build.mjs"), speedAssets.get().file("speed-runtime/hook.js").asFile)
}
tasks.named("preBuild") { dependsOn(prepareSpeedPayload, bundleSpeedHook) }
tasks.withType<Test>().configureEach {
    dependsOn(":speed-runtime:assembleDebug")
    systemProperty("speed.fixture.apk", rootProject.file("speed-runtime/build/outputs/apk/debug/speed-runtime-debug.apk"))
    systemProperty("speed.android.sdk", providers.environmentVariable("ANDROID_HOME").orElse(providers.environmentVariable("ANDROID_SDK_ROOT")).orElse("").get())
}

dependencies {
    implementation("com.android.tools.build:apksig:9.4.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    // Compose BOM 统一管理 Compose 版本
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.11.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")

    debugImplementation("androidx.compose.ui:ui-tooling")
}
