# 归账 NAS 0.5.13

Android 0.1.201 新增同一台 NAS 的局域网 IPv4 换址。已配置自选 CA 的手机可在「设置 → NAS 同步 → 安全传输」验证并更新地址。服务器证书需由原 CA 签发并同时包含原配对 IP 和新 IP。地址未变的用户无需重新配对。

镜像 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.5.13` 支持 `linux/amd64`，在「连接与备份 → 下载安卓 App」和 `/android/` 提供 Android 0.1.201。NAS 会在开放下载前核验发布者签名和 APK 的 SHA-256。安装包和 [GitHub Android Release](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.201) 一致。

本次更新内置 APK、下载配置及镜像版本。同步协议、家庭成员权限、账本数据结构及挂载目录保持不变。

[部署说明](DEPLOYMENT.md)提供普通 Compose、HTTPS 叠加配置和 HTTPS 单文件配置。已有部署先备份 `data/`，保留 `.env`、`tls/`、服务名和端口，将现有 Compose 的 `image` 或 `KAPI_IMAGE` 更新为 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.5.13`。在原部署目录执行以下命令。

```sh
docker compose pull
docker compose up -d
```

使用多个 `-f` 文件的部署继续使用原来的文件组合。手机沿用原配对和家庭连接。回退可在原配置里恢复原镜像标签，继续挂载同一数据和证书路径。

也可使用 [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags) 的 `jvsheng/guizhang:0.5.13`。随附的 Compose 可通过 `.env` 中的 `KAPI_IMAGE` 切换镜像源。

## 新安装

解压部署 ZIP，将 `.env.example` 复制为 `.env`，把示例地址改为自己的 NAS 局域网 IPv4。首次使用 HTTPS 时，在解压目录中用 OpenSSL 3 执行以下命令，地址同样需替换。仅在可信局域网开放服务，勿将端口转发至公网。

```sh
sh tls-init.sh ./tls 192.168.1.10
docker compose -f docker-compose.full.yml up -d
```

面板地址为 `https://NAS地址:8789/panel/`，首次面板令牌保存在 `data/panel-token`。仅向自己的设备分发 `tls/ca.crt`，请保管好私钥。

## 离线安装

下载两个附件及 SHA256SUMS，在同一目录运行 `sha256sum -c SHA256SUMS`。通过后执行 `docker load -i Guizhang-NAS-0.5.13-linux-amd64.tar.gz`。保留 Compose 默认 GHCR 标签，启动时使用 `up -d --pull never`。
