# 归账 NAS 0.6.3

本次更新镜像内置的 [Android 0.1.232 正式版](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.232) 及签名更新清单，支持 `linux/amd64`。已配对的手机可在「设置 → 关于归账 → 检查更新」获取新版本。也可以直接从 NAS 的 `/android/` 下载。升级沿用 0.6.2 的数据格式、同步协议与家庭账本权限。

安卓端改进了支付宝扫码付款的实付金额识别和退出详情后的提醒收起。微信平台订单会对照门店、商品及收款主体，分类依据不足时提示核对。原有账单不会自动改名或改分类。

## 核对疑似重复账单

1. 打开「连接与备份 → 检查账本」。在同一账本、记账人和收支方向下，交易标识相同的两笔会列在一起。两笔都没有交易标识时，会核对账户、交易秒数、商户和金额。每次最多显示 50 项待核对内容。
2. 对照金额、时间、账户、来源、备注和编号，必要时打开详情。检查不会自动合并或删除。无法确认时可以保留两笔。
3. 确认重复后，点击多余记录旁的「移除这笔」，再次核对要移除和保留的记录。服务端复核双方版本及编辑权限，先备份，再同步删除。家庭成员只能移除自己的记录。含附件或已关联退款的原单无法在这里移除。
4. 如有误操作，点击「预览回滚」。回滚依据整个空间的快照，可能包含其他变更，请先同步各设备并核对预览。共享空间只恢复本人流水。最多保留 14 份快照，单个文件上限 128 MiB。

已归档账户单列展示，不再误报为缺失账户。缺失、超出账本范围或已删除且没有名称的账户仍提示核对。正式实例拒绝已知的自动化测试设备和保留测试流水编号，不会在升级时自动清理已有流水。

## 安卓下载

在「连接与备份 → 下载安卓 App」或 `/android/` 获取正式 APK。NAS 验证发布者签名、文件大小和 SHA-256 后才提供本地下载。下载不需要账本令牌，账本与管理接口仍需鉴权。旧内测用户请保留原应用并先备份，按[迁移说明](https://github.com/hongjiahao371-pixel/kapi/blob/android/0.1.232/kapi-android/APP-UPDATES.md)操作。

## 升级

[部署说明](DEPLOYMENT.md)提供普通 Compose、HTTPS 叠加配置和 HTTPS 单文件配置。已有部署先停机备份整个 `data/`、`.env`、`tls/` 和 Compose 文件，保留原数据卷、配置、服务名和端口，将现有 Compose 的 `image` 或 `KAPI_IMAGE` 更新为 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.6.3`。在原部署目录执行以下命令。

```sh
docker compose pull
docker compose up -d
```

使用多个 `-f` 文件的部署继续使用原来的文件组合。手机沿用原配对和家庭连接。回退可在原配置里恢复原镜像标签，继续挂载同一数据和证书路径。请勿用旧备份覆盖升级后新增的流水。

也可使用 [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags) 的 `jvsheng/guizhang:0.6.3`。随附的 Compose 可通过 `.env` 中的 `KAPI_IMAGE` 切换镜像源。

## 新安装

解压部署 ZIP，将 `.env.example` 复制为 `.env`，把示例地址改为自己的 NAS 局域网 IPv4。首次使用 HTTPS 时，在解压目录中用 OpenSSL 3 执行以下命令，地址同样需替换。仅在可信局域网开放服务，勿将端口转发至公网。

```sh
sh tls-init.sh ./tls 192.168.1.10
docker compose -f docker-compose.full.yml up -d
```

面板地址为 `https://NAS地址:8789/panel/`，首次面板令牌保存在 `data/panel-token`。仅向自己的设备分发 `tls/ca.crt`，请保管好私钥。

## 离线安装

下载两个附件及 SHA256SUMS，在同一目录运行 `sha256sum -c SHA256SUMS`。通过后执行 `docker load -i Guizhang-NAS-0.6.3-linux-amd64.tar.gz`。保留 Compose 默认 GHCR 标签，启动时使用 `up -d --pull never`。
