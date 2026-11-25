# 测试与质量保障（Testing）

> **读者**：贡献者 / 想判断"改完能不能合"的人。
> 回答四件事：**有哪些测试、怎么跑、什么算过、改了共享契约怎么办**。

## 一、测试金字塔

| 层 | 是什么 | 规模 | 怎么跑 |
|---|---|---|---|
| **单测**（Java） | EmbeddedChannel / 进程内起端口，覆盖引擎/路由/编解码/调度/配置/监控 | **759 项**，125 个测试类 | `hutil build test` |
| **单测**（Rust） | `src/**` 内 `#[cfg(test)]` + `tests/` 集成 | **113 项**（含组级闸 5 项） | `cd impl/rust && cargo test --offline --release` |
| **单测**（Go） | 各包 `*_test.go` | 10 个包全绿 | `cd impl/go && go test ./...` |
| **端到端冒烟** | **真起 fat jar 进程**，六协议各链路 | 22 项 | `hutil e2e-smoke`（**不自行打包**——须先 `clean` + `package` 自建 fat jar，缺 jar 直接退出；两个子命令，连写会报错） |
| **跨端一致** | Go↔Rust 同入参、响应**解码后**逐条比 | **31 项**（含声明式 8 条） | `hutil e2e-lang-stub` |
| **三前保真** | 同 jar 同入参，Go/Rust/nginx 响应必须一致 | 17 项 | `hutil parity-check` |
| **契约锚** | 三端本地契约 vs **活的** `/__api` 服务化层 | 2 端 | `hutil check-lang --anchor` |
| **性能** | 容器化 4C8G 压测 + 容量反推 | — | `hutil container-perf` / `hutil capacity` |

> **三条语言实现（Go / Rust / OpenResty）的代码与测试在 `preview/multi-lang` 分支**——
> `main` 上只保留 `仓库根`。本页凡 `cd impl/rust` / `cd impl/go` 或提 `impl/testdata` 处，
> 均需先 `git checkout preview/multi-lang`。

## 二、什么算"改完能合"

**最小集**（任何改动）：对应语言的单测全绿。

| 你改了什么 | 必跑 |
|---|---|
| Java 主代码 | `hutil build test` |
| `impl/rust` | `cargo test --offline --release` |
| `impl/go` | `go test ./...` |
| `pom.xml` / 依赖 | `tools.build test` + **`tools.dev.check_packaging`** |
| **共享契约**（`contract` / `/__api` / 声明式语法 / 门面方法） | `tools.dev.check_lang` + **`tools.dev.e2e_lang_stub`** + `parity_check` |
| `framework/<宿主>/` 或 profile | 对应宿主的 build + smoke |
| 大改动（跨多模块/改执行链） | 上述 + **`tools.dev.e2e_smoke`** |

> 纪律：**小改动只做针对性验证；全量 e2e 仅大改动或用户明确要求时跑。**

## 三、覆盖率

```bash
hutil build coverage     # 跑测试 + 出 target/site/jacoco/
> **跑覆盖率前删 `target/jacoco.exec`**：JaCoCo 默认追加，旧 exec 混着上次编译产物的数据会产生「Execution data does not match」警告，并可能让部分类的缺口失真（2026-11-17 干净重采验证：删除后失配警告清零，总量与缺口清单逐字节不变，证明既有基线为真）。hutil cov                # 汇总各模块覆盖率
```

> 目前**未设覆盖率门槛**（不进 CI 门禁）——用它找"没测到的分支"，不用来凑数。
> Go/Rust 侧暂不出覆盖率报告。

## 四、质量纪律（本项目实测沉淀，重要）

1. **测试要有牙**。写完问「它能被写错的实现打破吗？」不确定就**反向注入缺陷**试一次。
   本会话靠这个抓到 3 处恒真测试（含一条新加的守卫第一版就没牙）。
2. **改完自己的修复再审一轮**。
3. **验运行时行为前，先确认产物含本次改动**：
   `unzip -p target/hermitix-*.jar .../X.class | grep 新字段`
   ——本会话曾因 jar 没重打包，把"代码 bug"误诊一整轮。
4. **报性能数字必须能复现第二次**。本会话 4 次栽在测量工具上
   （同机口径、单次采样、多进程求和虚高、客户端高连接自爆）。
   铁律：**凡经 `_merge_go` 的数字都不当速率**，裁判是服务端 `/status` 计数差 + 真实墙钟。

## 五、新增一个协议时要补什么

清单见 [设计方案/平台公共/02 §2 新协议接入清单](设计方案/平台公共/02-运行时骨架与脚本引擎.md)，
并有工具可查完整性：

```bash
hutil new-protocol <模式名>    # 对照《02》§7
```

## 六、测试资产在哪里

| 套件 | 位置 |
|---|---|
| Java 单测 | `src/test/java/` |
| Rust 单测 | `impl/rust/src/**` 的 `#[cfg(test)]` + `impl/rust/tests/` |
| Go 单测 | `impl/go/internal/**/*_test.go` |
| 跨端夹具 | `impl/testdata/lua-fixture/demo/`（Java 侧样例在 `scripts/httpServer/`） |
| 工具 | `tools/dev/`（统一入口，勿在根目录新增脚本） |
