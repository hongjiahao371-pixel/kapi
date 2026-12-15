# 归账 Android 0.1.202

[下载正式 APK](https://github.com/hongjiahao371-pixel/kapi/releases/download/android-v0.1.202/guizhang-android-0.1.202.apk) · [版本说明与校验文件](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.202) · [Android 工程和构建指南](kapi-android/README.md) · [NAS 与 Docker 部署](https://github.com/hongjiahao371-pixel/kapi/blob/main/kapi-sync/DEPLOYMENT.md)

手机可独立记账。GitHub 正式包名为 `kapi.ledger`，可覆盖升级同签名正式版。旧内测包 `kapi.ledger.debug` 请使用对应的升级包，切勿卸载清空原数据或同时启用两个包的自动记账和同步。

本版精简了首页，月度汇总下方直接显示每日账单。「多选」移至首个日期行右侧，首页金额取消千分位逗号并保留两位小数。

在「设置 → NAS 同步 → 安全传输」中，已配置自选 CA 的用户可以验证并更新同一台 NAS 的局域网 IPv4 地址。新证书需由原 CA 签发，且同时包含原配对地址与新地址。验证通过后保留原配对、家庭账本和同步进度。

[图标生成脚本](tools/redraw-category-icons.py) · [分类组件](kapi-android/app/src/main/kotlin/kapi/ledger/ui/CategoryArtwork.kt) · [界面测试](kapi-android/app/src/androidTest/kotlin/kapi/ledger/ui/CategoryArtworkUiTest.kt)

本仓库遵循 [PolyForm Noncommercial 1.0.0](LICENSE)，商业使用需另行书面授权。详见[授权说明](LICENSING.md)和[版权声明](NOTICE)。
