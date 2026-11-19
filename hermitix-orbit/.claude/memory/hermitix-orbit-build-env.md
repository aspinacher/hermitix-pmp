---
name: hermitix-orbit-build-env
description: hermitix-orbit 构建/运行环境：JDK·Maven·Go 路径未配 PATH；前端单 Vite 工程；测试跑 SQLite（无 Testcontainers）、权威验证打容器；技术栈＝无 Spring Boot / 全 Java / Jackson 3 / Jetty
metadata: 
  node_type: memory
  type: project
  originSessionId: 58cea1fe-8e48-43f5-b6a4-2eabafae2396
  modified: 2026-10-21T02:25:21.023Z
---

本地构建 hermitix-orbit（`D:\workspace\project\hermitix-orbit`）**JDK · Maven · Go 都不在 PATH**，先手动指定：

- **JDK 25**：`export JAVA_HOME=/c/Users/aspinacher/.jdks/jdk-25.0.5+8`（2026-11-18 P1：17→25）
- **Maven**：`export PATH="$JAVA_HOME/bin:/d/SoftWare/apache-maven/bin:$PATH"`；**本地仓库是
  `D:\SoftWare\apache-maven\repository`**（不是 `~/.m2`）。需联网（aliyun 镜像），`mvn -o` 会失败。
- **Go**：`C:/Users/aspinacher/sdk/go1.27.1/bin`（改工具源码后要重编，见 [[hermitix-orbit-go-assistant-tool]]）。

**技术栈现状**：**无 Spring Boot**（自研极简内核）、**全 Java**（无 Groovy）、**Jackson 3**
（命名空间 `tools.jackson.*`，注解仍是 `com.fasterxml.jackson.annotation.*`）、Jetty。全局规则见仓库根 `CLAUDE.md`。

**测试形态**：`mvn test` ＝ 单测 + 黑盒 HTTP（真起端口），**库走默认 SQLite**；**仓库里没有
Testcontainers**（pom 无该依赖——旧笔记/文档写「Testcontainers MySQL」是**过时**的）。只在 **MySQL**
暴露的坑，唯一验法是**打容器**：`deploy` → `api_smoke`。**2026-11-11 容器环境已修复**——批次收口必须补整栈验证（工具 `test` 任务描述写的「真实 MySQL 容器」与实现不符，待修）。

**坑：MySQL 用具名卷 `hermitix-orbit-db`（`docker-compose.yml`），`deploy` 的 `--force-recreate` 不删它**——
数据跨 deploy、跨会话一直在。于是 `api_smoke` **不幂等**：它建的账号（`board-viewer` / `qa-lead`…）
会被下一轮当「已存在」撞 1005，报一项无关失败。**别把它当回归**：先 `docker exec hermitix-orbit-db-1 mysql
-uroot -phermitixorbit_root -N -e "select username,create_time from hermitix-orbit.sys_user"` 看那账号是不是上轮/上会话留下的
（2026-10-21 实测：`admin` 停在 10-18，冒烟账号停在当天凌晨）。要真干净得 `docker compose down -v` 清卷。

**前端**（只有一个 Vite 工程）：`app/frontend/`；`npm run build` → 产物落
`app/backend/src/main/resources/static/`（随 `mvn package` 进 jar）。各插件前端在
`app/plugins/<id>/frontend/src/`，由**同一个** Vite 工程编译（宿主用 `import.meta.glob` 汇总各
插件 `pages.ts`）。**改前端后必须 rebuild + 重打包 + 重启**，否则看的是旧 assets（见 [[hermitix-orbit-static-asset-staleness]]）。

**容器**：`tools/bin/hermitix-orbit-tool.exe deploy` 一条命令「构建产物 → 重建全栈（app / mysql / redis / rustfs /
可观测）→ 核对构建指纹」。**坑**：宿主机有 `java -jar` 占着 8080 时 `mvn package` 的 repackage 会失败
（jar 被占用）——先 `taskkill //F //PID <pid>`（Git Bash 里写 `//F`）。

关联：[[hermitix-orbit-static-asset-staleness]]、[[hermitix-orbit-go-assistant-tool]]、[[hermitix-orbit-data-stack]]。

## 2026-11-12 DSH 会话环境补记

- **新 checkout 要补 `tools/config/local.yaml`**（不入库）：javaHome/mavenHome 抄记忆里路径；没有它 deploy 的宿主构建直接报错并指路。
- **DSH 派生的进程环境缺 `%LocalAppData%`** → go build 报 `GOCACHE is not defined` → 构建时显式设 `GOCACHE`（落 `target/go-build/`，禁系统临时目录）。
- **commit 前 git 身份**：新 checkout 没配 user.name/email → 从 `git log -1 --format='%an|%ae' origin/main` 取并设仓库级（署名只署 aspinacher）。
- **整机 commit（提交内存）可能被孤儿测试进程吃光**（2026-11-12 实测：847 个别的项目的 `hutil.test` 孤儿占 38GB，物理内存看着空闲、vite 却分配 100KB 都失败）→ 「内存不足」先查 commit 水位（`Get-CimInstance Win32_OperatingSystem` 的 FreeVirtualMemory）与进程分组统计，别只看物理内存。
- **本机 9000/9001 被占**：compose 宿主端口走 `.env` 覆盖（见 [[hermitix-orbit-docker-images-mirror]] 2026-11-12 补记）。
