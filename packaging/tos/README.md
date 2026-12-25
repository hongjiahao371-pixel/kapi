# 归账记账同步服务 — TerraMaster TOS 7 打包说明

本分支（`tos`）为 **归账（Guizhang）** 自托管 NAS 同步服务端 `kapi-sync` 的 **铁威马 TOS 7 原生单包 `.deb`（`x86_64` + `aarch64`）** 适配分支，独立于 `main` 分支维护。

## 产品定位与组件范围

- **核心记账客户端**为归账 Android App（独立离线可用）。
- **本安装包（`kapi-sync`）**仅包含自托管同步服务端 `kapi-sync`、桌面账单读取组件 `guizhang-import.jar`（搭配 `jlink` 精简 JRE，按需单次调用，不常驻 JVM）及经过发布者签名校验的 `guizhang-android-0.1.232.apk` 本地下载文件。
- **不包含** `cmd/kapi-commerce` 商业订单核验后台。

## 首次使用（无需 SSH）

1. 在铁威马 TOS 7 应用中心安装并启动「归账记账同步服务」。
2. 点击桌面图标，系统将在浏览器新标签页打开 `http://<NAS-IP>:8787/panel/`（因面板安全头启用了 `X-Frame-Options: DENY` 与 `frame-ancestors 'none'`，采用 `open_path: true` 独立窗口打开）。
3. 首次打开页面将自动进入**「初始化归账 NAS 面板」**向导，可一键复制默认生成的 64 位高强度随机令牌或自行设置（32–256 位字符）。
4. 保存后令牌以 `0600` 权限原子写入 `/usr/local/kapi-sync/data/panel-token`，首次初始化接口随后永久关闭。
5. 登录页面底部及面板「连接与备份」中均可直接访问 `/android/` 下载正式版 Android APK，随后在面板中生成 6 位配对码（10 分钟有效）完成手机配对。

## 运行时文件清单（TOS 7 §12.9.6）

| 路径 | 用途 | 升级/卸载策略 |
| --- | --- | --- |
| `/usr/local/kapi-sync/bin/kapi-sync` | 静态编译 Go 同步服务端主程序 | 随安装包更新 |
| `/usr/local/kapi-sync/depends/guizhang-import.jar` | 桌面账单导入解析器（按需调用） | 随安装包更新 |
| `/usr/local/kapi-sync/depends/jre/` | `jlink` 裁剪的匹配架构精简 JRE 17 | 随安装包更新 |
| `/usr/local/kapi-sync/depends/android/` | 公开签名版 Android APK 与清单（`/android/`） | 随安装包更新 |
| `/usr/local/kapi-sync/data/` | 账本日志、快照备份、家庭空间、`panel-token`（`0600`） | 升级与普通卸载严格保留 |
| `/usr/local/kapi-sync/logs/` | 运行日志目录（不含敏感令牌） | 随 `purge` 清理 |

## 许可证

- 项目主许可证：`PolyForm Noncommercial 1.0.0`（见 `LICENSE`、`NOTICE`、`LICENSING.md`），仅供个人/家庭非商业免费自托管使用。
- 账单导入组件第三方许可证见 `/usr/local/kapi-sync/depends/licenses/`。
- 内置精简 JRE 许可证见 `/usr/local/kapi-sync/depends/jre/legal/`。
