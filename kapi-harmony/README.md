# 归账 · HarmonyOS 0.4.30

这是归账的 ArkTS / ArkUI 原生工程，适配手机和平板。应用标识为 `cn.guizhang.ledger`，版本码为 `10049`，工程最低兼容版本为 API 12。部分识别、系统卡片及提醒能力受系统版本、授权及华为审核结果限制。

## 下载和安装范围

[发布构建 HAP](https://github.com/hongjiahao371-pixel/kapi/releases/download/harmony-v0.4.30/guizhang-harmony-0.4.30.hap) · [发布说明](https://github.com/hongjiahao371-pixel/kapi/releases/tag/harmony-v0.4.30) · [校验清单](https://github.com/hongjiahao371-pixel/kapi/releases/download/harmony-v0.4.30/SHA256SUMS)

**请保留已有应用与账本。** 该文件采用华为应用市场发布签名（`release / app_gallery`）。它不能在普通设备上直接点开安装，华为也限制通过 bm 安装这种签名的应用。遇到错误 9568402 时，卸载已有版本不能解决签名限制，且可能导致本地数据丢失。[华为 bm 文档](https://developer.huawei.com/consumer/cn/doc/HarmonyOS-Guides/bm-tool/)

目前没有面向普通用户的测试邀请或商店安装入口。手机和平板上已安装的本机调试版本无需更换。

## 开发者本地构建

1. 在安装 HarmonyOS SDK 26 的 DevEco Studio 中打开本目录 `kapi-harmony`，完成依赖同步。本次使用 SDK 26.0.0.105。
2. 选择 `default` 产品、`entry` 模块。构建 Release HAP 时选择 release 构建模式。未配置签名时，输出位于 `entry/build/default/outputs/default/`。
3. 在独立测试设备运行时，使用自己的应用标识、调试证书和授权设备对应的 Profile。开发者需为所用标识单独申请受限权限，特别是闪控球的 `ohos.permission.USE_FLOAT_BALL`。原项目的权限及签名不会随源码转移。请勿提交本机签名配置。
4. 使用 Node.js 和 TypeScript 5.9.3 复测导航逻辑，可在本目录运行以下命令。测试使用模拟时钟和滚动组件，无需真实账本。

```sh
npm install --no-save --package-lock=false --ignore-scripts typescript@5.9.3
node --test tests/navigation-dock.test.cjs
```

## 本轮验证

同版本调试构建在平板上验证了横竖屏、分屏、浅深色、键盘避让、页签切换、返回位置和桌面启动。发布 HAP 单独完成签名、权限清单、版本与载荷校验，未在应用市场安装。仓库保留可公开的导航回归测试，未上传私有测试数据和设备调试资料。

本工程原创部分沿用仓库的 [PolyForm Noncommercial 1.0.0](../LICENSE) 和 [版权声明](../NOTICE)。第三方组件及数据来源保留各自的权利。
