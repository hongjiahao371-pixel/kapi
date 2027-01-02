# 归账

**Android 0.1.253** 会按微信、支付宝详情里的实际扣款方式匹配账户。只有一张通用银行卡时，明确的储蓄卡付款会自动选中它。遇到组合付款、卡片信息冲突或看不清的情况，归账会请你核对。本版还改进了商户文字复核和跨渠道查重。手机可独立使用。Docker 镜像内含新版 APK 和签名清单，继续使用 **NAS 0.6.3** 的同步服务和导入组件。

- [直接下载 Android 0.1.253 正式 APK（约 153 MiB）](https://github.com/hongjiahao371-pixel/kapi/releases/download/android-v0.1.253/guizhang-android-0.1.253.apk)
- [0.1.253 发布说明与 SHA-256 校验文件](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.253)
- [Android 0.1.253 源码与构建说明](https://github.com/hongjiahao371-pixel/kapi/tree/android/0.1.253/kapi-android)
- [下载、旧内测迁移与爱发电接入说明](kapi-sync/INDEPENDENT-ANDROID.md)
- [NAS 0.6.3 原版说明](kapi-sync/RELEASE-0.6.3.md) · [NAS 安装、HTTPS、家庭账本与备份](kapi-sync/DEPLOYMENT.md)
- [Compose 配置](kapi-sync/deploy/docker-compose.yml) · [HTTPS 完整配置](kapi-sync/deploy/docker-compose.full.yml) · [原版离线镜像（内置 Android 0.1.232）](https://github.com/hongjiahao371-pixel/kapi/releases/tag/nas-v0.6.3) · [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags)

部署带 APK 的镜像后，从 NAS 的 `/android/` 或“连接与备份 → 下载安卓 App”直接下载。也可使用上面的 GitHub 入口。下载不需要账本令牌，账本和管理接口仍需原有鉴权。

公开镜像可用 [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags) 的 `jvsheng/guizhang:0.6.3-android-0.1.253` 或 GHCR 的 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.6.3-android-0.1.253`，部署时请固定版本。已有部署只需更新镜像，沿用原数据目录、HTTPS 证书、环境变量和家庭连接。升级前请备份。

Android 源码在独立分支 `android/0.1.253` 维护。主分支提供 NAS 与订单服务源码和部署配置。最新安卓客户端以 Release 中的正式 APK 为准。

## 纯血鸿蒙 · HarmonyOS 0.4.30

支持手机和平板。本版优化了悬浮 Dock、横屏侧边导航、分屏滚动与页面切换。

**安装前请注意**　HAP 使用华为应用市场发布签名（`release / app_gallery`）。普通用户无法从 GitHub 下载后直接安装，已有测试版请保留原应用与数据。当前未提供应用市场或邀请测试链接。[华为安装限制说明（9568402）](https://developer.huawei.com/consumer/cn/doc/HarmonyOS-Guides/bm-tool/)

- [下载鸿蒙 0.4.30 发布构建 HAP](https://github.com/hongjiahao371-pixel/kapi/releases/download/harmony-v0.4.30/guizhang-harmony-0.4.30.hap) · [发布说明](https://github.com/hongjiahao371-pixel/kapi/releases/tag/harmony-v0.4.30) · [SHA-256 校验文件](https://github.com/hongjiahao371-pixel/kapi/releases/download/harmony-v0.4.30/SHA256SUMS)
- [鸿蒙独立分支、源码和开发者调试方法](https://github.com/hongjiahao371-pixel/kapi/tree/harmony/0.4.30/kapi-harmony)

## 官方爱发电主页

打开安卓 App 的「设置 → 归账 Pro」发起购买。月度 ¥6.90（31 天）、年度 ¥69（365 天）、终身 ¥99。月度和年度手动续费。付款后返回归账，App 会自动核对。建议在 App 内保存购买凭据，换机或重装时可恢复权益。

[归账的爱发电主页](https://afdian.com/a/guizhangapp) 供查看创作者信息。单独在主页赞助的订单不会自动绑定到 App。

## 授权与商业使用

采用 [PolyForm Noncommercial 1.0.0](LICENSE)，允许协议范围内的个人及非商业用途；商业使用需另行书面授权。归账保留官方商业发行和收费 Pro 功能的权利。详见 [授权说明](LICENSING.md) 和 [版权声明](NOTICE)。第三方依赖仍遵循各自协议。
