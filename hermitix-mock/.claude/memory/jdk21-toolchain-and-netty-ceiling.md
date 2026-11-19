# JDK 21 工具链与 Netty 兼容上限（2026-11-15 实测）

## 结论

- **运行时 JDK 21 + 源码级 `maven.compiler.release=21`**（不是 25）。
- **源码级 25 不可行**：Groovy 4.0.24 内置 ASM 与 jacoco 0.8.12 读不了 class v69
  ⇒ extensions 扫描链全灭（`Unsupported class file major version 69`）。
- **运行时 25 不可行**：Netty 4.1.115（本地 m2 最高，无 4.1.12x 可升）与 JDK 25 的 NIO 不兼容——
  实测 GroupInflightEndToEndTest **挂死**：连接 Established、Netty worker 无 IO 事件、客户端与 **curl** 都超时。
  同代码在 JDK 21 上全量测试 0 失败。
- 未来 Netty 升到 4.1.12x+ ⇒ 改 `tools/hutil/internal/jdk` 的 `MaxSupportedMajor` 为 25 即可，
  pom 的 release 无需动（25 能跑 21 字节码）。

## 工具链单一来源

`tools/hutil/internal/jdk`：选「**Netty 支持上限内的最高版本**」，扫 `~/.jdks` 与
Program Files 下常见发行版目录（`Microsoft/jdk-*`、`Eclipse Adoptium`、`Java`、`Zulu`）；
`HERMITIX_JAVA_HOME` 显式指定优先（做对照实验用）。
**maven 子进程强制注入该 JAVA_HOME**——否则 `mvnw` 会悄悄用环境里的旧 JDK。

## 三个真踩过的坑

1. **包内 jre 必须与构建 JDK 同版本**：dist 曾硬编码 graalvm-ce-17.0.9 ⇒ jre 是 v61 而 jar 是 v65
   ⇒ 装完起不来（`UnsupportedClassVersionError`）。现在 dist 的 findJDK 复用 internal/jdk。
2. **Netty `shutdownGracefully(0, 5, SECONDS)` 改静默期会抛**
   `IllegalArgumentException: timeout: 5 (expected >= quietPeriod (200))`——两参单位不一致。
   更糟的是它会让测试的 finally 中断 ⇒ **系统属性残留** ⇒ 后续测试连锁失败（一次改动炸出 55 个失败）。
   **教训：改"关停"这类公共路径前，先想清楚失败时资源清理会不会被跳过。**
3. **JDK 21+ 的 `availableProcessors()` 返回值变了**（容器感知）⇒ 依赖「核数/2」的默认值会变
   ⇒ 测试里硬编码的期望值（如 `scriptThreads: 16`）会失效。断言应锁「配置里的值」而非推导值。

## 诊断方法（可复用）

- **全量跑失败但定向跑全绿** ⇒ 测试类之间相互干扰（共享系统属性 / 端口 / 线程组时序），
  不是单个测试的逻辑缺陷，也不是回归。判据：同一份代码换 JDK 对照跑。
- **挂死取证**：`jstack` 看线程栈（客户端卡在 `HttpClientImpl.send` / 服务端 worker 空闲 select
  ⇒ 连接建立了但服务端不处理）；再用 `curl` 打同一端口（curl 也超时 ⇒ 与客户端无关）；
  再看 `Get-NetTCPConnection` 的连接归属（Listen/Established 的 PID）。
- **cmd 的 `%ERRORLEVEL%` 展开时机**：`cmd /c "x > log && echo EXIT=%ERRORLEVEL% > f"` 里
  `%ERRORLEVEL%` 在 cmd 解析时就展开了 ⇒ **永远是上一条命令的值**。用
  `& hutil ... ; ("EXIT=" + $LASTEXITCODE) | Out-File` 取真实退出码。

**2026-11-18 更新**：统一改造已升 JDK 25（Temurin 25.0.5）+ Netty 4.2.21.Final + release 25（v69）——
本条的「上限 21」已解除（`jdk.MaxSupportedMajor=25`，Jacoco 0.8.16 支持 v69）。决策记录在仓库
`docs/开发手册/adr/D6-jdk25-unified-refactor.md`；本条保留作历史（Netty 4.1.115 时代的坑仍是回退位）。
