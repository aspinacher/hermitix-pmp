---
name: no-container-build-fast-build
description: 铁律——构建制品一律在宿主（app/agent/consumer 镜像都是「宿主产物+精简运行镜像」）；打包/deploy 跳全量测试；等待用轮询、禁长 sleep（更禁 sleep infinity 常驻构建容器）
metadata: 
  node_type: memory
  type: feedback
  originSessionId: 7516f820-5102-4ea7-9bed-650dad21f1c2
  modified: 2026-11-03T17:00:53.498Z
---

规则（用户 2026-11-04 令，登记 S-190）：

1. **禁止在容器内构建制品**。app / agent / consumer 镜像都是「宿主产出 + 精简运行镜像」；
   容器里不跑 `mvn` / `go build` / `npm`。
2. **优化构建速度**：`package` / `deploy` 都带 `-DskipTests`——全量测试是 `--task test` 的事，
   不塞进打包/deploy。
3. **禁止超长 sleep**：等待一律**轮询**；不写死长 `sleep`，更不起 `sleep infinity` 的常驻构建容器。

**Why**：上一会话以为「本机无 JDK」，起了一个 `hermitix-orbit-build`（oraclelinux:9-slim + `sleep infinity`，
挂载仓库与 `~/.m2`）容器，在里面 `mvn test`——既慢，又是**另一套工具链**（OL9 旧 Maven vs 宿主 3.9.x），
同一构建两边结果可能不同、出问题要两处排查。实测宿主 JDK/Maven **本来就能用**（`tools/config/local.yaml`
已配 JDK25(.jdks/jdk-25.0.5+8;当时配的是 graalvm-17) + apache-maven），「本机无 JDK」是误判。

**How to apply**：任何编译/打包都走**宿主** Maven/Node（见 [[hermitix-orbit-build-env]]）。执行机 fat-jar 用
`hermitix-orbit-tool build_agent`（宿主 → `target/hermitix-orbit-agent.jar`，镜像只 COPY）。要跑测试单独 `--task test`。
别再用 `docker run ... mvn` 或 `sleep` 等构建。
