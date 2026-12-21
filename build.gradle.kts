// 根构建脚本：统一管理插件版本
// 组合：Gradle 9.8.2 + AGP 9.4.1 built-in Kotlin + Compose 编译器插件 2.4.21
plugins {
    id("com.android.application") version "9.4.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
