# 归账 Android 0.1.251

[下载正式 APK](https://github.com/hongjiahao371-pixel/kapi/releases/download/android-v0.1.251/guizhang-android-0.1.251.apk) · [版本说明与校验文件](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.251) · [Android 工程和构建指南](kapi-android/README.md) · [NAS 与 Docker 部署](https://github.com/hongjiahao371-pixel/kapi/blob/main/kapi-sync/DEPLOYMENT.md)

新版统一微信、支付宝、云闪付和支持的手机银行消费明细分类，结合商品信息、收款方和交易摘要给出建议。用途或付款账户不明确时，请先核对。重复打开同一笔详情时，归账会尽量沿用已有草稿。

手机可独立记账。GitHub 正式包名为 `kapi.ledger`，可覆盖升级同签名正式版。旧内测包 `kapi.ledger.debug` 请使用对应的升级包，切勿卸载清空原数据或同时启用两个包的自动记账和同步。

[首次迁移及内测权益说明](kapi-android/APP-UPDATES.md)

重新打开已入账的支付详情时，归账会按提醒偏好显示「已记录」。需要另记一笔时，点「再记一次」后核对并确认。微信扫码付款页会对商户名做局部复读。同一笔交易的商户名相差一个汉字时，可在「核对商户」中对比并选择是否更正原账。

在「设置 → NAS 同步 → 安全传输」中，已配置自选 CA 的用户可以验证并更新同一台 NAS 的局域网 IPv4 地址。新证书需由原 CA 签发，且同时包含原配对地址与新地址。验证通过后保留原配对、家庭账本和同步进度。

[图标生成脚本](tools/redraw-category-icons.py) · [分类组件](kapi-android/app/src/main/kotlin/kapi/ledger/ui/CategoryArtwork.kt) · [界面测试](kapi-android/app/src/androidTest/kotlin/kapi/ledger/ui/CategoryArtworkUiTest.kt)

本仓库遵循 [PolyForm Noncommercial 1.0.0](LICENSE)，商业使用需另行书面授权。详见[授权说明](LICENSING.md)和[版权声明](NOTICE)。
