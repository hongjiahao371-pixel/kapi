# 归账 Android 0.1.200

[下载正式 APK](https://github.com/hongjiahao371-pixel/kapi/releases/download/android-v0.1.200/guizhang-android-0.1.200.apk) · [版本说明与校验文件](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.200) · [Android 工程和构建指南](kapi-android/README.md) · [NAS 与 Docker 部署](https://github.com/hongjiahao371-pixel/kapi/blob/main/kapi-sync/DEPLOYMENT.md)

手机可独立记账。GitHub 正式包名为 `kapi.ledger`，可覆盖升级同签名正式版。旧内测包 `kapi.ledger.debug` 请使用对应的升级包，切勿卸载清空原数据或同时启用两个包的自动记账和同步。

本版精简首页和搜索入口，调整底栏与页面切换。分类面板和账本使用纯色圆角图标，支持搜索分类和查看选中路径。统计图中的分类符号沿用图表配色。

[图标生成脚本](tools/redraw-category-icons.py) · [分类组件](kapi-android/app/src/main/kotlin/kapi/ledger/ui/CategoryArtwork.kt) · [界面测试](kapi-android/app/src/androidTest/kotlin/kapi/ledger/ui/CategoryArtworkUiTest.kt)

本仓库遵循 [PolyForm Noncommercial 1.0.0](LICENSE)，商业使用需另行书面授权。详见[授权说明](LICENSING.md)和[版权声明](NOTICE)。
