---
name: hermitix-orbit-docker-images-mirror
description: "容器镜像一律经国内镜像源拉取（用户 2026-11-12 定）：Docker Hub 直连不通、Docker Desktop 重置会清空本地镜像；deploy 已自动经镜像源补拉 + 重打标准 tag；附 docker-credential-desktop 的 PATH 坑"
metadata:
  node_type: memory
  type: project
---

**规则（用户 2026-11-12 指示）：容器镜像全部通过国内源拉取，不走 Docker Hub 直连。**

**Why**：2026-11-12 实测——Docker Desktop 重装/重置后**本地镜像缓存全空**（`docker images` 零行），
`deploy` 的 `docker compose up` 要拉 mysql/redis/rustfs/grafana 等镜像，而
**registry-1.docker.io 直连不通**（dial tcp 超时）；国内镜像源
（docker.m.daocloud.io / docker.1panel.live / hub.rat.dev / docker.xuanyuan.me）TCP 443 全通。

**How to apply**：
- **deploy 已内置自检（S-239）**：compose up 前读编排里的 `image:` 清单（排除 `:local` 本地构建物），
  缺的按镜像源顺序拉取并 **tag 回权威名**（compose 里的 image 名保持权威，仓库不被镜像源前缀污染）；
  已存在的镜像自动跳过（幂等）。
- **手工补法**（工具不在手边时）：`docker pull docker.m.daocloud.io/library/mysql:8.4` →
  `docker tag docker.m.daocloud.io/library/mysql:8.4 mysql:8.4` → `docker rmi` 镜像源名那份。
- **坑：凭据助手不在 PATH**——用**绝对路径**调 docker.exe 时，CLI 仍要按 PATH 找
  `docker-credential-desktop`（`~/.docker/config.json` 的 credsStore），找不到就报
  `error getting credentials`（与网络无关，别往镜像源方向查）。**先把
  `C:\Program Files\Docker\Docker\resources\bin` 加进 PATH 再调 docker**。
- compose 里 kafka 已直接写成 `docker.m.daocloud.io/apache/kafka:latest`（历史先例）——
  工具对「已带 registry 主机」的引用先试它自己、再给镜像源变体，不重复前缀。
- quay.io 的镜像（keycloak，sso profile）走 `quay.m.daocloud.io`。

关联：[[no-container-build-fast-build]]（容器只跑不建）、[[hermitix-orbit-build-env]]。

## 2026-11-12 部署实测补记（S-240，工具已修）

- **Docker Desktop 用户级重装后 CLI 插件发现失效**：`docker info` 的 `Plugins:[]`、`docker compose` 报 unknown command，但 `~/.docker/cli-plugins/docker-compose.exe` 单跑是好的 → 工具新增 `composeCommand()` 兜底（探测失败即用独立二进制），deploy / deploy_plugins / changed 全部走它。
- **官方库镜像在镜像源上必须带 `library/` 前缀**：`docker.m.daocloud.io/mysql:8.4` 四源全败，`library/mysql:8.4` 一次到位；命名空间镜像（prom/rustfs）不加。`mirrorCandidates` 已修 + 单测钉住。
- **宿主 9000/9001 被本机常驻服务占着**（用户的 rustfs-svr 等）：compose 的宿主端口本就是 `${RUSTFS_PORT:-9000}` 形态 → 本机放未入库 `.env`（`RUSTFS_PORT=19000`）即可，别的机器零影响；`.gitignore` 已补 `.env`。
- **本机 rustfs-svr 等个人容器与 hermitix-orbit 栈并存是常态**：deploy 前别动用户自己的容器，撞端口走 .env 覆盖。
