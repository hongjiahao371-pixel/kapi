# 归账

**Android 0.1.237** 改进微信平台订单商户、支付宝交易详情识别和流体云时间显示。手机可独立使用，Pro 可从 App 内购买。新版 Docker 镜像只更新 Android 下载包和签名清单，继续使用 **NAS 0.6.3** 的同步服务与导入组件。

- [直接下载 Android 0.1.237 正式 APK](https://github.com/hongjiahao371-pixel/kapi/releases/download/android-v0.1.237/guizhang-android-0.1.237.apk)
- [0.1.237 发布说明与 SHA-256 校验文件](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.237)
- [Android 0.1.237 源码与构建说明](https://github.com/hongjiahao371-pixel/kapi/tree/android/0.1.237/kapi-android)
- [下载、旧内测迁移与爱发电接入说明](kapi-sync/INDEPENDENT-ANDROID.md)
- [NAS 0.6.3 原版说明](kapi-sync/RELEASE-0.6.3.md) · [NAS 安装、HTTPS、家庭账本与备份](kapi-sync/DEPLOYMENT.md)
- [Compose 配置](kapi-sync/deploy/docker-compose.yml) · [HTTPS 完整配置](kapi-sync/deploy/docker-compose.full.yml) · [原版离线镜像（内置 Android 0.1.232）](https://github.com/hongjiahao371-pixel/kapi/releases/tag/nas-v0.6.3) · [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags)

部署带 APK 的镜像后，从 NAS 的 `/android/` 或“连接与备份 → 下载安卓 App”直接下载。也可使用上面的 GitHub 入口。下载不需要账本令牌，账本和管理接口仍需原有鉴权。

公开镜像可用 [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags) 的 `jvsheng/guizhang:0.6.3-android-0.1.237` 或 GHCR 的 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.6.3-android-0.1.237`，部署时请固定版本。已有部署只需更新镜像，沿用原数据目录、HTTPS 证书、环境变量和家庭连接。升级前请备份。

Android 源码在独立分支 `android/0.1.237` 维护。主分支提供 NAS 与订单服务源码和部署配置。最新安卓客户端以 Release 中的正式 APK 为准。

## 官方爱发电主页

打开安卓 App 的「设置 → 归账 Pro」发起购买。月度 ¥6.90（31 天）、年度 ¥69（365 天）、终身 ¥99。月度和年度手动续费。付款后返回归账，App 会自动核对。建议在 App 内保存购买凭据，换机或重装时可恢复权益。

[归账的爱发电主页](https://afdian.com/a/guizhangapp) 供查看创作者信息。单独在主页赞助的订单不会自动绑定到 App。

## 授权与商业使用

采用 [PolyForm Noncommercial 1.0.0](LICENSE)，允许协议范围内的个人及非商业用途；商业使用需另行书面授权。归账保留官方商业发行和收费 Pro 功能的权利。详见 [授权说明](LICENSING.md) 和 [版权声明](NOTICE)。第三方依赖仍遵循各自协议。
