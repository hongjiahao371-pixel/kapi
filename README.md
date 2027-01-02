# 归账 Android 0.1.253

[下载正式 APK](https://github.com/hongjiahao371-pixel/kapi/releases/download/android-v0.1.253/guizhang-android-0.1.253.apk) · [版本说明与校验文件](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.253) · [Android 工程和构建指南](kapi-android/README.md) · [NAS 与 Docker 部署](https://github.com/hongjiahao371-pixel/kapi/blob/main/kapi-sync/DEPLOYMENT.md)

微信、支付宝账单按实际扣款账户匹配。零钱和零钱通归入微信，余额和余额宝归入支付宝。银行卡优先按银行、卡种和尾号匹配。明确使用储蓄卡且账本内只有一个通用储蓄卡账户时，会自动选中它。组合支付、卡片信息不清或没有对应信用卡时，请手动选择。

新版会按需复核付款方式、商户名称和微信交易单号。还改进了支付宝已付款但待收货订单的识别，以及银行和钱包记录的重复核对。

手机可独立记账。GitHub 正式包名为 `kapi.ledger`，可覆盖升级同签名正式版。旧内测包 `kapi.ledger.debug` 请使用对应的升级包，切勿卸载清空原数据或同时启用两个包的自动记账和同步。

[首次迁移及内测权益说明](kapi-android/APP-UPDATES.md)

重新打开已入账的支付详情时，归账会按提醒偏好显示「已记录」。需要另记一笔时，点「再记一次」后核对并确认。微信扫码付款页会对商户名做局部复读。同一笔交易的商户名相差一个汉字时，可在「核对商户」中对比并选择是否更正原账。

在「设置 → NAS 同步 → 安全传输」中，已配置自选 CA 的用户可以验证并更新同一台 NAS 的局域网 IPv4 地址。新证书需由原 CA 签发，且同时包含原配对地址与新地址。验证通过后保留原配对、家庭账本和同步进度。

[图标生成脚本](tools/redraw-category-icons.py) · [分类组件](kapi-android/app/src/main/kotlin/kapi/ledger/ui/CategoryArtwork.kt) · [界面测试](kapi-android/app/src/androidTest/kotlin/kapi/ledger/ui/CategoryArtworkUiTest.kt)

本仓库遵循 [PolyForm Noncommercial 1.0.0](LICENSE)，商业使用需另行书面授权。详见[授权说明](LICENSING.md)和[版权声明](NOTICE)。
