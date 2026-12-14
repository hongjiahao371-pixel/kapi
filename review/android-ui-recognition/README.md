# 归账 Android UI 与识别：Work 整合输入

这是经过真实 Git 对象还原的 Dot 改动，不是 APK、整包发布或已经合并的源码。只包含 Android Kotlin 源和关联测试的差异，不含 APK、试用模式、签名、构建配置、个人账单、Docker/NAS 服务或独立新功能。

Work 当前目标 `android/0.1.187`：`0e2766fae7c606d3847b3c929edc62c44765cda7`。保留 Work 的变更；不要直接覆盖冲突文件。

1. `01-recognition-core-and-capture.patch`：以本地生产关联快照 4791b47 为起点，对已结算证据、支付状态、识别金额/方向、重复凭证、自动入账与读屏许可做修正。
2. `02-merchant-and-coloros-ui.patch`：在上一步的目标内容上，加入微信/支付宝商户证据分流、待办确认卡及 ColorOS 风格（高斯柔光、按钮对齐、首页收纳、资产 UI、深浅色及大字）；带关联 Kotlin 测试。
3. `manifest.json` 记录补丁 SHA-256 和逐文件比较结果。`direct-apply` 只表示该文件在 Work 里的字节与 Dot 原始底本一致或两边都未新增，不代表整组补丁能在 Work 一次应用；`mechanical-merge` 只表示文本三方合并无标记，不代表语义、测试或编译通过。如还原 Dot 改动，必须按 01 → 02 顺序；整合 Work 要在独立工作树逐文件合并，不可自动覆盖 `review-conflict` 或补回 `missing-in-work` 后假定通过。Android 的 NAS 配对/安全连接页面只有原有客户端 UI 对齐，Android SyncCoordinator 只是对现有配对状态拆分供展示；不变更服务器、协议或容器。本轮只交接 Android UI 与支付识别，不含后续本地搜索算法（拼音、联想、容错），不含试用读屏、打包变体，也不覆盖 Work 的已有改动。
4. 建议先合并核心识别的闸门、解析、商户，再处理 Android 管线与待办 UI；确认原 Work 规则与能力不被回退。检查正式 Gradle、Room 架构及生产签名保持原样；合成样本覆盖微信/支付宝支付成功与失败、重复和冲突、已关闭的自动记账，以及首页/大字/底栏。真实账单准确率、速度未经此整合验证。

此提交只提交交接资料；不会改变任何 Android 运行代码。两组补丁按顺序来自已交付优化的真实源树，不能把对旧树的两个补丁直接视作在 Work 上已通过验证。
