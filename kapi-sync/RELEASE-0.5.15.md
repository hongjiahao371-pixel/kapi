# 归账 NAS 0.5.15

通过 NAS 下载 Android 0.1.209 正式版。已配对手机可直接核验签名更新清单，优先从同一台 NAS 下载对应安装包。旧内测用户请先保留原应用，联系发行者获取迁移包。

镜像 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.5.15` 支持 `linux/amd64`，在「连接与备份 → 下载安卓 App」和 `/android/` 提供 Android 0.1.209。NAS 会在开放下载前核验发布者签名和 APK 的 SHA-256。安装包和 [GitHub Android Release](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.209) 一致。

本次更新内置 APK、下载配置及镜像版本。同步协议、家庭成员权限、账本数据结构及挂载目录保持不变。

[部署说明](DEPLOYMENT.md)提供普通 Compose、HTTPS 叠加配置和 HTTPS 单文件配置。已有部署先备份 `data/`，保留 `.env`、`tls/`、服务名和端口，将现有 Compose 的 `image` 或 `KAPI_IMAGE` 更新为 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.5.15`。在原部署目录执行以下命令。

```sh
docker compose pull
docker compose up -d
```

使用多个 `-f` 文件的部署继续使用原来的文件组合。手机沿用原配对和家庭连接。回退可在原配置里恢复原镜像标签，继续挂载同一数据和证书路径。

也可使用 [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags) 的 `jvsheng/guizhang:0.5.15`。随附的 Compose 可通过 `.env` 中的 `KAPI_IMAGE` 切换镜像源。

## 新安装

解压部署 ZIP，将 `.env.example` 复制为 `.env`，把示例地址改为自己的 NAS 局域网 IPv4。首次使用 HTTPS 时，在解压目录中用 OpenSSL 3 执行以下命令，地址同样需替换。仅在可信局域网开放服务，勿将端口转发至公网。

```sh
sh tls-init.sh ./tls 192.168.1.10
docker compose -f docker-compose.full.yml up -d
```

面板地址为 `https://NAS地址:8789/panel/`，首次面板令牌保存在 `data/panel-token`。仅向自己的设备分发 `tls/ca.crt`，请保管好私钥。

## 离线安装

下载两个附件及 SHA256SUMS，在同一目录运行 `sha256sum -c SHA256SUMS`。通过后执行 `docker load -i Guizhang-NAS-0.5.15-linux-amd64.tar.gz`。保留 Compose 默认 GHCR 标签，启动时使用 `up -d --pull never`。
