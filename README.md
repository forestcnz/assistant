# 雕雕快跑

雕雕快跑是一个免 Root 的 Android 应用变速工具（支持 Android 10 及以上）。在手机上选择目标应用，配置倍率并生成变速安装包，即可加速兼容的界面动画与本地计时节奏；安装后可在应用内切换倍率，或打开悬浮调速面板在目标应用中随时调节。`1×` 恢复正常速度。

完整使用与兼容范围见[应用变速说明](docs/app-speed.md)。

## 主要功能

- **选择任意可变速应用：** 主页列出手机桌面可启动的应用，支持按名称或包名搜索；系统应用会提示无法替换安装。
- **生成变速安装包：** 在私有目录备份目标应用的原版 APK 与全部分包，嵌入变速模块、重新签名并校验；失败不会替换已有备份索引。
- **倍率控制：** 支持 0.25×～10× 的多档倍率，可单独加速界面动画，也可同时加速兼容的本地计时。
- **悬浮调速：** 点击「悬浮调速并打开应用」，在目标应用上方显示悬浮面板，可随时切换 0.5×、1×、2×、3×、5×。
- **安装与恢复：** 通过系统安装确认安装变速版，支持重新安装备份的原版安装包。

## 权限

| 权限 | 用途 |
| --- | --- |
| 悬浮窗 | 在目标应用上方显示悬浮调速面板 |
| 安装未知应用 | 安装生成的变速版或备份的原版安装包 |
| 通知 / 前台服务 | 悬浮调速面板运行期间保持前台服务 |

## 注意事项

- 重新签名的安装包通常需要先卸载当前版本；卸载会清除目标应用的本地数据，请先使用目标应用自身的备份功能。雕雕快跑只备份安装包，不包含账号和应用数据。
- 变速效果因应用实现而异；服务端控制的等待、自绘动画、WebView 或独立子进程可能不受影响。
- 完整原理、兼容范围与限制见[应用变速说明](docs/app-speed.md)。

## 构建与测试

需要 JDK 17、Android SDK 37、Node.js 20.11+、npm 和 Python 3；Windows 可用 `SPEED_PYTHON` 指定 Python 可执行文件。Gradle 会自动安装构建工具、打包脚本、构建运行模块，并下载固定版本的运行模块依赖；首次构建需联网。

```bash
# 生成调试 APK
gradle assembleDebug

# 运行单元测试（包含真实 APK 的 Manifest 改写、资源保持、对齐与重新签名验证）
gradle testDebugUnitTest

# 校准运行模块的计时逻辑
cd tooling/speed-runtime && npm test
```

这些检查不替代 Android 真机上的补丁安装、模块加载和实际动画效果验证。

## 版本与发布

`speed` 分支独立维护版本与发布，与 `master` 分支互不影响。版本号需要手动升级，标签也由维护者手动创建；推送 `speed-v<版本号>` 标签后会触发 `.github/workflows/android-release.yml` 构建 debug / release APK 并发布预发布 Release，例如：

```bash
# 升级 gradle.properties 里的 appVersionName / appVersionCode 并提交后
git tag speed-v0.1.0
git push origin speed-v0.1.0
```

为避免和 `master` 分支雕雕助手的应用内更新冲突：

- 标签只使用手动创建的 `speed-v*` 前缀，不占用 master 的 `v*` 标签；
- 发布均为预发布（prerelease）并设置 `latest=false`，不会成为 GitHub 的 latest release，因此 master 应用读取的 `releases/latest/download/update.json` 不受影响；
- 制品名称使用 `speedrun-*`，Release 工作流并发组与 master 隔离。
