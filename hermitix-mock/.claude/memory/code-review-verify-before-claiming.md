---
name: code-review-verify-before-claiming
description: 审查必须先实测再下结论——本项目 3 条"推理判断"被实测推翻；无锁+volatile 是误报高发模式
metadata:
  type: feedback
---

审查类任务中，**任何基于代码阅读的判断都必须先用最小探针实测确证，再写入报告**。禁止把
"看起来不对"当成缺陷输出。

**Why:** 2026-10-29/30 一轮走查中，我在主线程靠读码推断出多条"缺陷"，实测后被推翻三次：

1. **`FixedHeaderCodec.findNextMagic` 越界读** — 我说循环上界 `readableBytes()-1` 会让
   `getShort` 越界。实际算术恰好落在 `writerIndex` 内，合法；且该路径已有测试
   `TcpCodecTest.java:163 fixedHeader_resyncAfterGarbage` 覆盖并全绿。
   教训：**先 grep 测试覆盖再报"未覆盖的路径有 bug"**。
2. **"测试输出中文乱码 = 工具链缺陷"** — 我先判为 `maven.py` 的问题，修完发现仍乱码。
   深挖（三轮 Maven 对比实验 + 裸 JVM stdout 字节分析）证明：`logs/service.log`
   536 行中文 `utf8_strict=OK`、FFFD=0、mojibake=0，**日志落盘完全正常**；乱码只发生在
   Claude Code 会话 shell 的 git-bash 代码页。
   mojibake 的判定手法可复用：把可疑中文段 `encode('gbk').decode('utf-8')`，若还原出
   合法 CJK 即"曾被按 GBK 转码"；分不清时用 `chr` 十六进制 codepoint 输出，别直接打中文
   （终端会二次污染，误导判断）。
3. **`maven.py` 修完宣称"修复中文乱码"** — 表述过强。该处修的是真实的死代码缺陷
   （`decode(enc, errors='replace')` 永不抛错 ⇒ GBK/cp936 回填永不执行），
   但**它并不能修复乱码**，两件事必须分开陈述。

**误报高发模式（我这轮的共同病根）**：看到 `volatile` + 无 `synchronized` 就判"有竞态"。
`AbstractNettyServerBootstrap` 就是这么误报的——我只看到 `start()/shutdown()` 无锁、
`serverChannel` 有读写窗口，没继续读下去；实际 `stopRequested` 复查那段（bind 完成后
再关一次）恰好覆盖了两种交错，**没有孤儿 socket**。同理 `FixedHeaderCodec` 也是只看
边界算术开头就下结论。
→ **纪律：把可疑函数的"兜底/复查"段落读完再判断**，尤其不要漏掉函数尾部的补偿逻辑。

**How to apply:** 报缺陷前先问"我用什么探针证明过"；没有探针的列"待确认"并写清验证方式。
报告里要显式区分「实测确证」与「代码阅读推断」，并保留自我推翻的记录（用户重视诚实）。
用户已注意到我这轮推翻率偏高（5 报 3 撤），所以**宁可少报、不可错报**——报错代价是浪费
用户时间去验证一个不存在的问题，漏报只是留待下次发现。

**可复用的两条手法**：

1. **编码问题别用眼睛看**——终端会把结论二次污染。判定 mojibake：把可疑中文段
   `encode('gbk').decode('utf-8')`，若还原出合法 CJK 即"曾被按 GBK 转码"；
   输出一律 ASCII 化（`<U+%04X>` 或 hex），别直接 print 中文。
   且务必**分清楚"日志落盘对不对"与"我的控制台看到什么"**——前者才是代码问题。
2. **文档里的"已知边界/已知限制"，要落成可执行测试**。例：《02》§3.4 原只有一句
   "规则拦截不是沙箱"，本轮补了 `ScriptValidatorTest$KnownBypass`（5 条穿透写法逐条实测），
   从此文档与实现被测试拴住——将来有人收紧判据，测试立刻失败，文档不会悄悄说谎。
   凡"诚实声明的能力边界"，都值得配一组钉住事实的用例。
3. **写完测试必须验证它有牙**：把修复临时改回旧实现（或 no-op），看测试是否真的红。
   实测结论分两等，报告里必须分开讲：
   - `GroupMetricsLifecycleTest` → 去掉修复 3/4 失败 = **真回归守卫**；
   - `JobIntegrationTest.signatureUsesIdentityNotHashCode` → 改回 `identityHashCode`
     后**依然全绿** = 只钉了不变量、**不是那个 bug 的守卫**（哈希碰撞无法稳定复现）。
   把第二种说成"覆盖了该缺陷"就是虚报。临时改实现验证后，记得 `git status` 复核无残留。

**最重要的一条：构造不出复现场景时，不要硬修。** 2026-10-30 我判断
`tools` 里三处 `terminate()+wait(timeout)` 会"Windows 上收不掉 JVM、泄漏端口"，
据此做了重构。**两次构造 fixture 都没复现**（JVM 带 60s shutdownHook / Python 装
SIGTERM 处理器延迟退出，在 Windows 上 terminate 都即刻生效）。
最后只以"finally 中异常会盖掉真正结果"这个**机制层面确定**的理由收尾，
并在提交信息里明写"这不是已验证的缺陷修复"。
病根与上次同源：**把推理链当成实证**。判据是反问自己"我能当场跑出反向证据吗"，
不能就只写机制分析、不下"缺陷"结论。

**修完自己的修复还要再审一遍——新代码常带来新缺陷。** 同一天我用"对抗式自审"
（不复述改动，而是逐条问"这个东西的最坏模式是什么、能量化吗"）查出
自己上一轮引入的泄漏：签名改用 `IdentityHashMap` 后没回收，每改一次脚本漏一条
旧 `JobTransaction`（实测：改 3 次，表从 1 涨到 4）。前一轮我"验证"过那个签名改动，
但只验了"测试会不会红"，没问过"这个 map 会不会只增不减"。
→ **审查自己的补丁时，重点看新增的容器/缓存/注册表有没有对应的淘汰路径**，
这类"只增不减"是引入型缺陷的头号形态。

相关：[[hermitix-verified-strengths-and-defects]]、[[verification-lean]]

**跨实现移植：用「同一批用例互校」，别手推期望值**（2026-11-07）。
把 Java 的 cron 扩展语法（`L`/`nW`/`n#m`/年）移植到 Go/Rust 时，我手推的 `6L`/`6#1` 期望值
**被代码纠正**——Quartz 里 6=**周五**、7 才是周六。做法：三端用**同一批 13 个输入**跑对照用例
（Java `CronExpressionTest#quartzExtensionsCrossEnd` / Go `TestCronQuartzExtensions` /
Rust `cron_quartz_extensions`），以**独立参考实现**（Java）为准绳。
→ 手推 + 单一实现自证，都会把**同一个错误**固化进三处；互校则是天然的三方对质。

**审查自己刚写的代码：逐条列"终止路径"，看它们是否对称**（2026-10-31 实测有效）。
同一个函数里往往有多条结束路径（正常返回 / 读超时 / IO 异常 / 拒绝 / 提前 return），
它们该做的收尾（关连接、清标记、回埋点 end、释放锁）**必须一致**。漏一条就是泄漏或状态卡死。
本轮靠这个镜片连查两处真缺陷：
- `UpstreamClient`：`readTimedOut`/`channelRead0` 都 `close()`，唯独 `exceptionCaught` 漏 → FD 累积。
- `ProxyServerHandler`：`metrics.end` 在方法末尾而非 `finally` → 异常路径漏 end，inFlight 只增不减。
做法：把函数里所有 `return`/`throw`/恢复点列出来，对每个问"该清的清了吗"。
配套：`try/finally` 收口永远优于"在末尾手动收尾"。
