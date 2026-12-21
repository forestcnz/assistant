# 雕雕助手使用文档

- [使用指南](../README.md)：安装授权、任务编辑、流程编排、素材管理、运行与备份。
- [脚本 API](script-api.md)：函数、参数、返回值和示例。
- [任务脚本编写指南](script-writing-guide.md)：从识别、点击和等待开始编写自动化任务。

## 维护参考

- [APP 全页面 UI 设计稿](app-ui-redesign.html)：53 个页面／浮层、78 个状态，包含可交互手机预览；[覆盖范围与源文件说明](ui-redesign/README.md)。
- [APP UI 设计稿 · 雾蓝暖白版](app-ui-redesign-blue.html)：保留原方案的独立配色副本；[配色说明](ui-redesign-blue/README.md)。
- [APP 原生流程编辑器设计稿](flow-editor-design.html)：任务入口、新建流程、大纲编辑、模块库、参数页和素材选择的 MVP 设计；[预览图](flow-editor-design-preview.png)。
- [局域网 Web 编辑器](lan-web-editor-design.md)：服务结构、任务文件和接口。
- [品牌素材](branding/startup-comic.md)：启动漫画、应用图标和运行图标的源文件与生成方式。

### Android 应用更新

正式版由 `vX.Y.Z` 标签触发。应用从 GitHub Releases 和 CNB 镜像的 Latest 并行读取 `update.json`，自动选用最先返回的清单，并下载正式签名 APK。检查更新、下载和安装入口位于「设置 → 版本」的应用更新卡片。已有正式版用户首次手动覆盖安装支持此功能的版本，后续可通过应用更新。

GitHub Actions 在发布 GitHub Release 后会同步制品到 CNB 镜像仓库 `forestcnz/assistant`，需要配置仓库 Secret `CNB_TOKEN`（具备 `repo-code:rw` 和 `repo-release:rw` 权限）；未配置或同步失败时只告警，不影响 GitHub 发布。镜像地址为 `https://cnb.cool/forestcnz/assistant/-/releases`，其中 `update.json` 与 GitHub 完全相同。

完整包和增量包同时提供 GitHub 与 CNB 下载地址。应用下载前会并行探测两个源，优先使用最先响应的源；下载失败时自动回退到另一个源。清单中的地址仍只允许本仓库 GitHub Release 地址，CNB 地址由已校验的 GitHub 地址推导。

发布流程从上一正式版生成 HDiffPatch 差分，合成结果与新版 APK 字节一致且差分小于全包一半时，才写入 `update.json` 的 `patches`。设备上已安装的 APK 与差分记录的版本和 SHA-256 一致时，应用优先下载增量包，合成失败后可选择「下载完整包」。首次升级到支持增量更新的版本会下载完整包。

手机端的 `libhpatchz.so` 来自 [HDiffPatch v5.1.3 Android SDK](https://github.com/sisong/HDiffPatch/releases/tag/v5.1.3) 的 `android_hpatchz/libs`，包括 `arm64-v8a`、`armeabi-v7a`、`x86` 和 `x86_64`。SDK ZIP 的 SHA-256 为 `d7b98bcd3efb05436e08bcf525136c81e7dc6713bc58260770a2793818167fb7`。
