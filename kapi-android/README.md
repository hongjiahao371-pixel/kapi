# 归账 Android 0.1.237

本分支提供归账 Android 0.1.237 的工程快照，版本码 2076208。可在 Android Studio 中打开 `kapi-android/`，同时保留仓库内的 `shared/recognition/` 供本地测试使用。根目录 README 中的正式 APK 链接对应已公开的 Release。

在「设置 → 关于归账 → 检查更新」可手动检查或启用每日自动检查。详见[应用内更新](APP-UPDATES.md)。

手机本地文字复核使用 PaddleOCR 识别模型和 ONNX Runtime，模型校验值、来源和许可证见[第三方说明](app/src/main/assets/licenses/receipt-ocr.txt)。

## 查看界面与识别逻辑

| 内容 | 源码 |
| --- | --- |
| 首页、记账与编辑 | [账本](app/src/main/kotlin/kapi/ledger/ui/LedgerScreen.kt) · [记一笔](app/src/main/kotlin/kapi/ledger/ui/AddTransactionScreen.kt) · [编辑](app/src/main/kotlin/kapi/ledger/ui/TransactionEditDialog.kt) |
| 主题与共用组件 | [主题](app/src/main/kotlin/kapi/ledger/ui/Theme.kt) · [底栏效果](app/src/main/kotlin/kapi/ledger/ui/LiquidGlass.kt) · [页面组件](app/src/main/kotlin/kapi/ledger/ui/PageChrome.kt) |
| 自动记账与核对 | [读屏入口](app/src/main/kotlin/kapi/ledger/auto/KapiAccessibilityService.kt) · [识别处理](app/src/main/kotlin/kapi/ledger/auto/AutoCapturePipeline.kt) · [待确认](app/src/main/kotlin/kapi/ledger/ui/DraftsScreen.kt) |
| 实况与悬浮窗 | [实况通知](app/src/main/kotlin/kapi/ledger/auto/ReceiptLiveNotification.kt) · [悬浮确认](app/src/main/kotlin/kapi/ledger/auto/BillOverlayService.kt) |
| 钱包识别与防重复 | [交易证据](core/src/main/kotlin/kapi/core/auto/ReceiptEvidence.kt) · [单笔判断](core/src/main/kotlin/kapi/core/auto/PaymentShape.kt) · [识别测试](core/src/test/kotlin/kapi/core/auto/) |

## 本地构建

使用 JDK 17、Gradle 9.8.0 和 Android SDK Platform 36。配置好 `ANDROID_HOME` 或在本地的 `local.properties` 中指定 `sdk.dir`。工程使用系统安装的 Gradle。首次构建需要访问 Google Maven、Maven Central 和 Gradle Plugin Portal。

从仓库根目录执行以下命令，生成可并存的“归账验证”调试包。

```sh
cd kapi-android
gradle -PkapiDebugSuffix=.verify :app:assembleDebug
gradle -PkapiDebugSuffix=.verify :core:test :app:testDebugUnitTest :nas-import:test
```

APK 输出到 `app/build/outputs/apk/debug/app-debug.apk`。调试包使用独立的 `kapi.ledger.verify` 包名和本机调试签名，默认禁用自动读屏组件。使用测试数据查看界面，不要卸载原版或覆盖已有账本。测试报告位于各模块的 `build/reports/tests/`。

## 公开范围

- 包含应用、核心库、导入模块、数据库结构、分类资源和可公开的测试。去掉了依赖私人交易、内部网络和实付环境的测试数据及用例，部分示例已替换为合成内容。
- 保留应用内的隐私说明和第三方许可。未附带签名密钥、发行方订单配置、个人账本或设备日志。默认构建不开启真实购买。
- 以仓库 [LICENSE](../LICENSE)、[NOTICE](../NOTICE) 和 [授权说明](../LICENSING.md) 为准。
