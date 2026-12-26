# 归账 NAS 0.6.3 部署

自 Android 0.1.201 起支持同一台 NAS 的局域网 IPv4 换址。已配置自选 CA 的手机可在「设置 → NAS 同步 → 安全传输」验证并更新地址。服务器证书需由原 CA 签发并同时包含原配对 IP 和新 IP。地址未变的用户无需重新配对。

## 拉取镜像部署

公开镜像托管于 [GitHub Container Registry](https://github.com/hongjiahao371-pixel/kapi/pkgs/container/kapi-nas)。当前支持 `linux/amd64`（x86-64 NAS），新部署和升级使用 `0.6.3-android-0.1.237`，镜像内置归账 Android 0.1.237。同步服务和导入组件沿用 NAS 0.6.3，健康检查仍显示 `0.6.3`。如只需升级手机，可直接从 [GitHub 下载 APK](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.237)，无需重启 NAS。

也可从 [Docker Hub](https://hub.docker.com/r/jvsheng/guizhang/tags) 拉取。在随附 Compose 对应的 `.env` 中设置 `KAPI_IMAGE=jvsheng/guizhang:0.6.3-android-0.1.237`，或在下方最小配置中直接替换 `image`。

新部署可复制 `deploy/docker-compose.yml` 到一个独立部署目录，或保存下面的最小配置为 `docker-compose.yml`：

```yaml
services:
  kapi-sync:
    image: ghcr.io/hongjiahao371-pixel/kapi-nas:0.6.3-android-0.1.237
    container_name: kapi-sync
    restart: unless-stopped
    ports:
      - "8787:8787"
    volumes:
      - ./data:/data
    environment:
      KAPI_PANEL_TOKEN: "${KAPI_PANEL_TOKEN:-}"
```

```sh
docker compose pull
docker compose up -d
```

访问 `http://NAS地址:8787/panel/`。安卓 APK 可从「连接与备份 → 下载安卓 App」或 `/android/` 下载。首次自动生成的面板令牌在部署目录的 `data/panel-token`，通过 NAS 私有终端读取，不要发给其他家庭成员。本人多设备配对和家庭成员邀请不是同一个凭据。HTTP 只用于可信局域网；HTTPS 配置见下文。

[NAS 0.6.3 原版说明](RELEASE-0.6.3.md)包含疑似重复账单的核对、移除和回滚步骤。

现有部署升级请保留原部署目录、数据卷路径、容器名、端口、环境配置、家庭空间 URL 及配对信息，仅调整镜像地址后更新。不要另建空数据目录，不要清库或重新配对。先停机备份，再恢复启动并升级。

## 原版 0.6.3 离线部署（内置 Android 0.1.232）

下载[Compose 部署包](https://github.com/hongjiahao371-pixel/kapi/releases/download/nas-v0.6.3/Guizhang-NAS-0.6.3-Compose.zip)和[NAS 0.6.3 离线镜像与校验文件](https://github.com/hongjiahao371-pixel/kapi/releases/tag/nas-v0.6.3)，在同一目录中执行以下命令。已有实例保留原 Compose 和挂载路径。新安装需先解压部署包并按下文配置。

```sh
sha256sum -c SHA256SUMS
docker load -i Guizhang-NAS-0.6.3-linux-amd64.tar.gz
```

离线镜像标签为 `ghcr.io/hongjiahao371-pixel/kapi-nas:0.6.3`。使用该标签，在部署目录中保留原来的 Compose 文件组合，启动时用 `up -d --pull never`。镜像不含用户账本、配对信息和 TLS 私钥。

## HTTPS

证书脚本需支持 `openssl verify -verify_ip` 和 `openssl req -addext`，建议使用 OpenSSL 3。部署 ZIP 中脚本位于根目录。完整单文件示例见 [docker-compose.full.yml](deploy/docker-compose.full.yml)，配套变量见 [https.env.example](deploy/https.env.example)。新部署先准备证书再启动，已有部署保留原数据、CA、容器名和配对配置。

先准备服务器证书与私钥，可使用受信任域名证书，也可用本项目脚本为自有 NAS 生成 CA：

```sh
sh scripts/tls-init.sh ./tls 192.168.1.10
```

`tls/ca.key` 只能保存在 NAS 上，不挂载给容器。只读挂载 `server.crt` 和 `server.key`，增加监听 `KAPI_TLS_ADDR=0.0.0.0:8789`、`KAPI_TLS_CERT=/run/guizhang-tls/server.crt`、`KAPI_TLS_KEY=/run/guizhang-tls/server.key`，映射局域网地址的 8789。源码中的完整叠加文件见 `deploy/docker-compose.https.yml`（部署 ZIP 中为根目录的 `docker-compose.https.yml`）；复制到部署目录并设置 `KAPI_TLS_BIND` 为你自己的 NAS 局域网 IP 后，使用 `docker compose -f docker-compose.yml -f docker-compose.https.yml up -d`。示例地址不是可用于其他用户的公共服务器。

安卓 0.1.114：设置 → NAS 同步 → 安全传输，导入公开 `ca.crt`，核对可信 NAS 终端提供的 SHA-256 指纹，校验并启用 HTTPS。保留原 HTTP 逻辑地址和配对，实际请求走验证后的 HTTPS，不更换家庭空间身份。校验失败不降回 HTTP。浏览器、iOS、鸿蒙不会自动信任自有 CA，应配置可信证书；不要跳过浏览器证书警告。

HTTP 8787 暂时保留旧设备兼容，尚未迁移设备仍是明文。双端口迁移期间不启用 HSTS，以免浏览器将旧 HTTP 8787 强制改成错误的 HTTPS 8787。不要把这些端口直接映射到公网。

自有 CA 默认10年，服务器证书1年。续期保留同一 CA，再运行脚本并重启服务；更换 CA 必须重新核对设备信任。

## 家庭、备份与回退

- 个人、每位成员的私有空间、家庭共享空间各自使用独立令牌、游标和日志。家庭成员平等，每人只能修改自己录入的家庭账单；服务器文件管理员仍必须可信。
- 创建家庭不会自动分享旧个人记录。不要把本人设备配对码当家庭邀请码。
- 完整迁移必须停机备份整个 `data/`、`.env`、`tls/` 和 Compose。单个空间 ZIP 不包含全部家庭及 TLS 配置。
- 升级不应清库、重新配对或改空间 URL。回退镜像与运行配置时保留当前数据，避免覆盖新写入。
- 新版禁止 URL 中放 token/access_token/api_key；面板使用请求头令牌与浏览器会话存储；认证失败按真实来源限流。旧日志及旧备份中的凭据不会被升级自动擦除。

## 从源码构建

从 [Android 0.1.237 Release](https://github.com/hongjiahao371-pixel/kapi/releases/tag/android-v0.1.237) 下载 APK、`release.json` 和 `SHA256SUMS` 到 `kapi-sync/android-release/`。如需复用原版同步服务，核对校验文件后从仓库根目录执行以下命令。

```sh
(cd kapi-sync/android-release && sha256sum -c SHA256SUMS)
docker build --platform linux/amd64 -f kapi-sync/deploy/Dockerfile.android -t kapi-sync:0.6.3-android-0.1.237 kapi-sync
```

如需重新编译同步服务，通过校验后，从仓库根目录执行 `docker build -t kapi-sync:0.6.3 kapi-sync`。部署时可在 `.env` 设置 `KAPI_IMAGE=kapi-sync:0.6.3`。依赖官方 Go、Gradle/JDK 与 Temurin 基础镜像；读取器仅在导入时启动，不常驻运行。独立构建入口包含源文件摘要与第三方许可。当前发布的现成镜像只验收 linux/amd64；不要将可交叉编译等同于 ARM NAS 真机验收。
