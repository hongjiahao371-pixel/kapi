# 归账 NAS 0.6.0

通过 NAS 下载 Android 0.1.223 正式版。已配对手机可直接核验签名更新清单，优先从同一台 NAS 下载对应安装包。旧内测用户请先保留原应用，联系发行者获取迁移包。

镜像 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.6.0` 支持 `linux/amd64`，在「连接与备份 → 下载安卓 App」和 `/android/` 提供 Android 0.1.223。NAS 会在开放下载前核验发布者签名和 APK 的 SHA-256。安装包和 [GitHub Android Release](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.223) 一致。

## 同步与恢复

- 在「连接与备份」查看每台设备最近上传、拉取时间、异常、待下发条数和备份告警。仅显示服务端观察到的进度，手机离线期间未上传的修改无法统计。断开设备会使本空间的旧令牌和配对码失效。移除家庭成员仍需使用家庭成员管理。
- 「检查账本」只列出疑似重复、缺失的引用和异常金额时间，不会自动合并或删除。点击查看原单，最多列出前 50 项。
- 恢复前让所有设备完成同步。选择本空间的快照预览，检查新增、修改、删除和跳过的条数。确认后会先保留恢复前的快照，再用新的同步版本写回。如需撤销，及时预览回滚。期间有新修改要重新预览。共享账本只恢复本人记录的流水，跳过其他成员和公共配置。不会回滚设备授权、家庭身份或 Pro 权益。
- 快照最多保留 14 份。单个文件限 128 MiB。设备离线修改在重新联网后仍可能参与合并。请定期将整个数据目录、证书及配置备份到其他存储。网页快照不能替代整机备份。
- 增量查询直接定位同步进度。日志达到 16 MiB 且版本数超过当前记录数两倍时，定期备份任务会整理旧版本。可手动整理，保留每条最新状态、删除标记和请求去重编号。

## 报表

「统计」显示所选账本截至筛选结束月的整月预算。家庭空间按记账人统计净支出，关联退款抵扣原记账人。「账户」按小时采样当天估值，最多保留 366 天，展示最近 30 个采样日。只计入可估值并参与净资产汇总的人民币账户。历史采样单独保存在数据目录，网页恢复不会重写历史。

## 升级

[部署说明](DEPLOYMENT.md)提供普通 Compose、HTTPS 叠加配置和 HTTPS 单文件配置。已有部署先备份 `data/`，保留 `.env`、`tls/`、服务名和端口，将现有 Compose 的 `image` 或 `KAPI_IMAGE` 更新为 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.6.0`。在原部署目录执行以下命令。

```sh
docker compose pull
docker compose up -d
```

使用多个 `-f` 文件的部署继续使用原来的文件组合。手机沿用原配对和家庭连接。回退可在原配置里恢复原镜像标签，继续挂载同一数据和证书路径。

也可使用 [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags) 的 `jvsheng/guizhang:0.6.0`。随附的 Compose 可通过 `.env` 中的 `KAPI_IMAGE` 切换镜像源。

## 新安装

解压部署 ZIP，将 `.env.example` 复制为 `.env`，把示例地址改为自己的 NAS 局域网 IPv4。首次使用 HTTPS 时，在解压目录中用 OpenSSL 3 执行以下命令，地址同样需替换。仅在可信局域网开放服务，勿将端口转发至公网。

```sh
sh tls-init.sh ./tls 192.168.1.10
docker compose -f docker-compose.full.yml up -d
```

面板地址为 `https://NAS地址:8789/panel/`，首次面板令牌保存在 `data/panel-token`。仅向自己的设备分发 `tls/ca.crt`，请保管好私钥。

## 离线安装

下载两个附件及 SHA256SUMS，在同一目录运行 `sha256sum -c SHA256SUMS`。通过后执行 `docker load -i Guizhang-NAS-0.6.0-linux-amd64.tar.gz`。保留 Compose 默认 GHCR 标签，启动时使用 `up -d --pull never`。
