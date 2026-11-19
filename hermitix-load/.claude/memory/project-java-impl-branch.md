---
name: project-java-impl-branch
description: java-impl 分支已立项并过了阶段 1 第一道闸门——Go 主线在 main 不动，双轨并行
metadata:
  type: project
---

**2026-11-10 建 `java-impl` 分支**，按 `docs/12-Java-Rust实现方案.md` 的
双轨方案做 Java 并行实现。实施计划在 **`docs/20-Java版实施计划.md`**。

**Why:** 用户 2026-11-10 要求"为当前项目创建一个 Java 版本重构的分支，
并进行相关代码开发"。docs/12 §5 原本的建议是"没有硬性语言要求就别迁"，
但用户明确要求，所以进入 §4 的双轨路径而不是劝说阶段。

**How to apply:**
- **Go 主线在 `main`，永不回合并**。docs/12 的三个前提约束之一就是
  "迁移过程中 Go 版始终保持可交付"——每次在 java-impl 上开工前先确认
  `git status` 干净、`main` 是绿的。
- 阶段顺序照 docs/20 §1：**阶段 1 的协程闸门是先决条件**，
  任一行为不成立该语言方案就不成立（不是"再试试别的写法"）。

## 脚本形态：jar + Groovy 已立项（用户 2026-11-10 明确要求）

设计在 **`docs/21-Java脚本形态.md`**。核心决定：**两种形态共享同一份
`com.bb_docs.hermitix.load.api.Script` 契约**，Groovy 不另起一套——两份契约就会有两份
指标口径，出现"jar 写的事务次数和 Groovy 写的不一样"，比没有 Groovy 更糟。

已落地（`10757d0`）：`api` 包七个类型（字段与 Go 版 `pkg/api` 逐一
对齐）、`script.JarLoader`（命名 URLClassLoader + manifest 入口发现）、
`scriptrun.ScriptFuncs`（压平成三段可调用 + 固定失败语义）。

**实测踩到两个契约设计错误**（都不是写错）：
1. manifest 属性名 `hermitix.script` 非法——`Attributes.Name` 只允许
   字母/数字/连字符，含点让 `getValue` 抛异常，且**运行时才炸、编译期
   无声**。改成 `hermitix-load-script`，并让加载器对坏键降级。
2. 命名加载器下 jar 里的类转不成具体类型（同名类两个 Class 对象，
   `ClassCastException`）。**这正是隔离要达到的效果**，不是 bug——
   assert 必须走共享接口。

**Groovy 体积实测结论（2026-11-10 补）**：8.93 MB **裁不动**。
按子系统拆开，`groovy`（编译器+运行时核心）占 60.9%（4.88 MB）；
试裁 `gui`/`tools`/`swing`/`test`/`mock` 五个包只省 0.5%（8.93→8.89 MB），
且裁剪后闭包/collect/字符串插值仍正常。所以不存在"只带解释器"的轻量形态，
要么接受约 9 MB，要么不上 Groovy。已写进 docs/21 §2.1。

## 阶段 2 已推进：metrics / throttle / http 驱动 / scriptrt 四块落地

两块都有**跨语言口径一致性断言**（期望值从 Go 侧实测抄，不是"看起来对"）。
两处踩坑值得记：

1. **蓄水池那条要用与 Go 侧逐位相同的 LCG**，不能"随便一个种子"。
   我用 java.util.Random(12345) 得均值偏离 16%，一度以为 Java 实现有偏——
   换成 Go 的同款 LCG 即差 2%。实现是对的，是**测试的随机源不同**。
2. **守卫要做证伪检查**。throttle 那条我先写成"与折算后的结果一样"，
   于是折算与不折算都绿。改成直接测"放行几个令牌"才问出
   "到底需不需要折算"——答案是不需要（burst 上限已经挡住那波），
   于是删掉了实现里那行多余的折算。

`tools/build/java.py test` 现在真跑 JUnit（console-standalone 一个 jar）。
注意 @Test 是**编译期**注解，jar 必须在 javac 的 classpath 上。

3. **搬实现前先读原侧源码**。我凭直觉写的两处都错了：
   关联规则的分隔符是 `=>`（两个字符）不是 `:`；
   检查点失败**是**计入 error 率的（只是单列一类）——
   后者靠 Go 侧 TestBucketErrorRate 的期望值（ErrCheckFailed=2 而
   ErrorTotal 期望 5）才定案。

## Java 侧还缺什么（对照 Go 的包）

| Go 包 | Java | 说明 |
|---|---|---|
| pkg/api | ✅ api | 脚本可见接口 |
| internal/metrics | ✅ metrics | 1s 分桶、蓄水池、分位数 |
| internal/throttle | ✅ throttle | open/fixed/closed |
| internal/httpdriver | ✅ httpdriver | HTTP 驱动 |
| pkg/scriptrt | ✅ scriptrt | Api 实现 + 三段耗时采样 |
| pkg/scriptrun | ✅ scriptrun | 三段生命周期压平 |
| internal/reporter | ✅ reporter | 终端实时 + 终局报表 |
| — | ✅ script | jar 加载、入口发现 |
| internal/scenario | ❌ | **场景解析**（阶段 3 的前置） |
| internal/agent | ❌ | 引擎循环（虚拟用户） |
| internal/pipeline | ❌ | 三段流水线 |
| internal/rendezvous | ❌ | 集合点 |
| internal/params | ❌ | 参数化（本地 + TDM） |
| internal/sla | ❌ | SLA 判定 |
| internal/sink | ❌ | 七个数据出口 |

## Go 主线在 java-impl 上的两处改动（都不是 Java 相关）

`git diff main java-impl -- internal/ pkg/ cmd/` 显示 20 个文件变，但只有 2 个提交碰过
Go 源码：
- `50c254e` fix(agent): sink 的输出目录按 CWD 解析 —— **真 Go bug**，
  整理目录时查出来的（同一场景换个目录跑，报告就散开）
- `1651df4` docs(dirs): CLAUDE.md 目录约定与实际结构对齐

其余 18 个文件只是 `tools/` 重组带来的**路径引用更新**（注释里的命令路径）。

## 当前进度（2026-11-13）

| 阶段 | 状态 |
|---|---|
| 0 立项实测 | ✅ JDK 25 在 `~/.jdks/graalvm-ce-25.0.2`（满足 docs/12 §2.1 的 JDK 21+） |
| 1 契约 + 协程验证 | ✅ **第一道闸门通过**（见下）；契约文档 `java/docs/contract/` 未写 |
| 2 最小闭环 | ✅ **五大块齐了**：metrics（13）throttle（9）http 驱动（8）
scriptrt（13）终端报表（6）+ **两版报表逐字节相同** |
| 3 指标比对 | ✅ **跑通**：`com.bb_docs.hermitix.load.agent.Runner` 最小引擎（单用户、duration/
iterations、jar 形态脚本）能真跑场景出报表；`tools/verify/verify_parity_run`
同一场景两版各跑一次，口径指标（迭代/错误率/事务数/avg/p95）三档迭代量
全 PASS；TPS 与 max 降级 INFO（度量运行时速度而非口径）。已并入 verify_all
（parityrun 项）。**注意**：Java 引擎还没有流控/多用户/sink/SLA，比对用
`run.mode=iterations` 钉死工作量而非 fixed TPS |
| 4 功能补齐 | ✅ **六个模块全部落地**（100 条测试全绿）：最小引擎（63deef2）→
多用户并发（06a82ab，语义对照 Go 的 internal/agent/runner.go）→ 流控接入
（6dd448d，sender 里 currentTPS>0 才 acquire）→ 参数化本地通道（88c5615，
每用户独立 Slot + .dat/.csv + 谨慎表头剥离）→ sink 六个（term/json/jsonl/
html/prometheus/controller）→ SLA 判定（9f7b928，"数据不足≠未达成"）。
**唯一边界：otlp sink 待 protobuf 依赖评估**（thirdparty 无 jar） |
| 5 切换 | 未开始 |

**阶段 4 的接线经验（下次接手直接看这里）**：

- **共用累计桶 → 每秒差分发增量**：Java 引擎所有用户共享一个 total 桶
  （Go 是每用户每轮一个小桶），sink 要的是"该秒增量"，所以
  `sink.Buckets.diff(cur, prev)`；Bucket/TxStat 的耗时字段是 `final`，
  不能整对象替换，只能就地 `fillInto`。
- **TxStat.errors 是懒建的空 map**（Bucket.errors 才预填六类）——diff 里
  `get(k)` 直接 NPE 过，必须 `computeIfAbsent`。
- **Fixed/Open 曾经没 `implements Limiter`**：编译期无人以接口用它们所以
  一声不响，引擎接线才炸。补了 `allThreeImplementLimiter` 契约测试。
- **parity 的 avg/p95 要有 2ms 绝对差地板**：亚毫秒区间两门语言 HTTP 栈
  固有差异会把 0.1ms 放大成 100% 假 FAIL；真口径错误是几十 ms 量级。
- **Java 进程在 Windows 对管道默认写 GBK**：比对/解析中文输出必须
  `-Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8`。
- **改 Java 用脚本改，别用 edit 工具**：`<`/`&` 这类实体会被 edit 吞掉
  （html 转义函数被吞过一次），且 edit 的行尾匹配老失败。

## 阶段 1 闸门已通过：luaj 3.0.1 协程三项行为

`java/src/main/java/com/bb_docs/hermitix/load/LuaCoroutineGate.java`，
用 `python tools/build/java.py gate` 跑（退出码 0/1，CI 可用）。

三项全过：yield 值能跨 Java 边界拿回；局部变量跨 resume 保留
（计数器 1→2）；Java 阻塞函数在协程内可调并拿到返回值。

**测的过程中四次误判都是探针自己写错，不是 luaj 不行**：
读了 resume 元组的 arg(1)（状态布尔）而非 arg(2)（yield 值）；
对 `coroutine.wrap` 已取回的值又 call 一次；注入函数要继承
`lib.OneArgFunction` 而不是裸 `new LuaFunction(){}`；
闸门"全绿但进程不退"（Luaj 起非守护线程）——最后一条是真bug已修
（加 `System.exit(0)`）。教训与 [[build-failure-can-masquerade-as-test-pass]]
同族：**探针的失败要先怀疑探针**。

相关：[[dependency-cost-vs-capability]]（选型先撞项目既定目标）、
[[project-state-2026-11-10]]（Go 主线的收尾状态）。
