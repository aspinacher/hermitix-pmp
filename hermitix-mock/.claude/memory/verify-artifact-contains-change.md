---
name: verify-artifact-contains-change
description: "验运行时行为（真进程/端到端）前，先确认被测产物真的含这次改动——本次因 fat jar 没重打包，把\"代码bug\"误诊了一整轮"
metadata:
  node_type: memory
  type: feedback
  originSessionId: 2258a176-b47c-4f92-996d-c536ac8a2db0
  modified: 2026-11-07T04:50:43.937Z
---

**验运行时行为前，先用一条命令确认「产物里确实有这次改动」，再去读日志。**

**Why:** 2026-11-07 修 Java 池参数热调整，改完直接起真进程验证，结果 10 秒内没有任何
resize 日志。我据此去查 `startPoolTuning()` 的调用顺序、`reloadConfig()` 的 overlay 解析、
`applyLimits` 的分支——全是白查。真正原因是 **fat jar 是 03:19 打的，改动在那之后**，
`unzip -p` 一看 class 里連 `poolTuner` 字段都没有。重新 `clean package` 后一次通过。

代价不只是时间：**错误根因会把修复方向带偏**（我当时的假设是"接线顺序错"），
而这类偏差在日志上看起来完全合理——服务起来了、配置读到了、只是没生效。

**How to apply:** 改完代码要起真进程/e2e 之前，先跑一条廉价的存在性检查：

- Java fat jar：`python -c "import zipfile;print(b'poolTuner' in zipfile.ZipFile(jar).read('.../X.class'))"`
- Go/Rust：确认 `go build`/`cargo build --release` **在这轮改动之后**跑过，且打的是同一路径
  （`tools.dev.load_test` 的 `build_lang()` 每次会重建，但手起服务时容易拿旧 exe）
- 更一般的问法：**「我现在跑的这个二进制，是哪份源码编译出来的？」** 答不上来就先别测。

补充：`Maven resources:resources` **只复制不删除**，所以从 src 删掉的资源会残留在
`target/classes` 里并被打进 jar——「改了 pom/删了资源」后必须 `clean` 再 `package`
（本项目 CLAUDE.md 的注意段也写了这条，`check_packaging` 会兜住回归）。

相关：[[lang-go-bench-noise]]（同为"别把没控住的变量当成结论"）、
[[perf-baseline-and-e2e-race]]、[[throughput-needs-non-gil-client]]。
