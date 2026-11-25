# D6 · 统一技术风格改造（JDK 25 + Netty 4.2 + 包前缀 .mock + 工程迁根）

2026-11-18。依据《统一技术风格规范 v1.1》（D:/workspace/hermitix-pmp/docs/统一技术风格规范-v1.md）
P1 阶段对 hermitix-mock 的工具链与结构改造决策。D5（JDK 21 时代）保留作历史记录。

## 1. 决策与落地项

1. **JDK 25**：`maven.compiler.release=25`（v69 字节码）。运行时 Temurin 25.0.5+8（`~/.jdks/jdk-25.0.5+8`）；
   `tools/hutil/internal/jdk` 的 `MaxSupportedMajor` 21 → 25（D5 的运行时上限随之解除）。
   新增代码按规范 §3 用 JDK25 定稿特性；存量代码不作特性改造（规范 §3 边界：P1 机械改造）。
2. **Netty 4.1.115.Final → 4.2.21.Final**：D5 记录的「JDK 22+ 连接 Established 但无 IO 事件」
   由 4.2 的 IO 层重写解除（D5 实测挂死的 GroupInflightEndToEndTest 在 4.2 上通过）。
   宿主 profile 的 netty-bom 前置仲裁规则保持不变。
3. **JaCoCo 0.8.12 → 0.8.16**：0.8.12 只认到 v66，v69 插桩会刷 IllegalClassFormatException；
   0.8.16 原生支持 Java 25。
4. **Groovy 4.0.24 → 4.0.33（仅补丁位）**：4.0.24 内置 ASM 上限 v66，脚本语义分析阶段读
   v69 平台类即抛 `GroovyBugError`（D5 预言、本轮实测：HttpGroovyScriptEngineIsolationTest
   3 失败；GroupInflightEndToEndTest 首请求惰性编译炸掉后挂死——脚本编译错误路径不回包，
   客户端干等）。4.0.33 内置 ASM 支持新 JDK 字节码，两个测试类随即全绿。
5. **Spring 全面移除**（规范 §1#4）：删 `framework/springboot/` 宿主入口与 pom `springboot`
   profile（spring-boot-starter 3.3.2 ×2）及 shade 的 `META-INF/spring.factories`
   AppendingTransformer；packaging 守卫「三宿主」改「双宿主」（micronaut/quarkus）。
6. **包前缀**：`com.bb_docs.hermitix.server.*` → `com.bb_docs.hermitix.mock.server.*`
   （纯插入 `.mock` 段，规范 §1#3）。git mv 保历史；全仓文本（312 文件 966 处 + 11 个
   scripts/*.zip 内 36 处 groovy/lua）同步改写；旧前缀全仓 grep=0（CHANGELOG 历史节保留原貌）。
7. **工程迁根**：`impl/java/` 整体 `git mv` 到仓库根（pom.xml/mvnw/.mvn/src/framework）；
   surefire workingDirectory `"\${project.basedir}/../.."` → `${project.basedir}`（测试 CWD=仓库根
   契约不变）；hutil `paths.JavaDir` = 仓库根；.gitignore/.gitattributes/文档路径全量同步。
8. **h2 降 test scope**（规范 §1#6）：`DbFactory` 的「模拟下游库」生产用法改为交易组 `lib/`
   自带驱动（DriverShim 组类加载器机制不变）；测试侧不受影响。P2 评估（2026-11-18）结论：固化组 lib/
   口径（《13-脚本工具库》§2.2 + DbFactoryGroupLibTest 钉死该路径）；MySQL 仿真库转为远期选项。

## 2. 升级连带成本（本轮实测抓到并修复的两处）

- **Netty 4.2 + JDK25 下「异步停机」时序侥幸失效**：`MetricsHttpServer.stop()` 与
  `AbstractNettyServerBootstrap.shutdown()` 原先 `close()`/`shutdownGracefully()` 均不等待即返回，
  「已停止」日志先于套接字真正释放——4.1 时代窗口小未暴露；4.2 后集成测试固定端口快速重绑
  必撞 `Address already in use`（MqIntegrationTest 13/27、TcpIntegrationTest 1/3 交替失败）。
  修法：`close().syncUninterruptibly()`（+ 置空 channel），metrics 同款。对生产「快速重启」
  是硬要求（停了就必须真的让出端口），非纯测试修补。
- **KafkaServerHandlerGapTest 硬编码调试路径** `D:\\workspace\\hermitix-mock\\.tmp\\gapdebug-hex.txt`
  （旧仓库绝对路径）——随仓库迁至 hermitix-pmp 后必炸；改写 `target/gapdebug-hex.txt`。

## 3. 验证

- `mvnw clean test`（JDK25 + Netty 4.2.21 + Groovy 4.0.33 + JaCoCo 0.8.16）：**840 用例 / 0 失败 / 0 错误 / 3 skip（134 个测试类）BUILD SUCCESS**，1.3 分钟。
  数字见本轮改造报告与 CHANGELOG 同轮记录。
- 旧前缀（点/斜杠/反斜杠三形态）全仓 grep=0（排除 .git/target）；pom 内 spring 关键词=0。
- hutil：go vet / go build 全绿；gofmt 除 17 个存量 CRLF 工作区文件（index 全 LF，提交不受影响）外干净。

## 4. 回退位

- 结构与包名：git revert 本次提交（全程 git mv 保历史，可逆）。
- 工具链：pom 单点改回（release 25→21、netty 4.2.21→4.1.115、groovy 4.0.33→4.0.24、jacoco→0.8.12）
  + `jdk.MaxSupportedMajor` 25→21（D5 §6 回退路径仍有效）。
