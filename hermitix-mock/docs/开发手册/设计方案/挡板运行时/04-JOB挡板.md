# 挡板运行时 · 04 JOB 挡板（定时调度）

> **读者**：**挡板开发者**、**使用者 / 联调**
> 代码：`mock/job/`
> 上游：《平台公共/02-运行时骨架与脚本引擎》

---

## 1. 职责定位

**不监听端口**的纯调度器：交易组 zip 中每笔交易即一个定时任务；到点触发脚本执行。**对外动作由脚本自身实现**（HTTP 调用 / MQ 发送等），挡板只负责"按时触发"。

## 2. 进程与配置

| 项 | 值 |
|----|-----|
| 启动 | `--mode=jobServer` |
| 端口 | 无（纯调度器）|
| 配置 | 仅 `scanIntervalSeconds`（默认 5s）与 scriptDir |
| 扫描 | 单线程 `job-scan` 定时器：每轮 `scanAll() + rebuildIfChanged()` |

## 3. 调度模型（JobScheduler）

### 3.1 线程与重建策略

```
线程池: 调度池 ScheduledExecutorService（max(2, CPU/2) daemon `job-fire`）
        + 执行池 `job-exec`（fixedThreadPool，脚本在其中跑，**不占调度线程**——J-4）
签名重建: 以**交易对象引用**的稳定身份键为签名对比
  （IdentityHashMap + 自增序号：同一对象恒等、不同对象必不等）
  不用 System.identityHashCode —— 哈希会碰撞，两个不同交易对象可能同值，
  导致交易已重建却判"未变化"、脚本更新后仍跑旧逻辑
  （解压覆盖写会更新 mtime，也不可用 mtime 做签名）
  未变化的任务 → 不打断 fixedRate 节奏（保周期稳定性）
  变化/新增   → 重启该任务调度
  消失        → 取消句柄
```

### 3.2 三种调度（schedule 三选一）

| 方式 | 引擎句柄 | 执行机制 |
|------|----------|----------|
| `cron` | CronExpression 自实现 | 链式调度：算下次→到点执行→再算下次→替换句柄 |
| `fixedRate`（秒）| — | `scheduleAtFixedRate(0, n)` |
| `fixedDelay`（秒）| — | 一次性 `schedule` 链：脚本**结束后**再等 n 秒排下一次（**非** scheduleWithFixedDelay——后者按提交返回到点，会退化成 fixedRate）|
| `enabled: false` / 定义无效 / cron 非法 | — | 注册句柄（签名取稳定身份键；future=null）但不调度 |

### 3.3 触发执行（fire）

```
fire(key, tx):
  JobRequestContext(headers: job/schedule/fireTime; attribute: fireCount 递增序号)
  → tx.execute(req, resp)
  → 成功/失败均记日志；response.getBody() 作为结果观测输出
观测: jobStates() → job/schedule/scheduled/fireCount 快照
```

## 4. CronExpression 自实现范围（Quartz 子集）

```
6/7 字段: 秒 分 时 日 月 周 [年]
支持:   * / ?(仅日周) / *\/n 步进 / a-b 区间 / a,b,c 列表 / a-b/n 组合
周值:   1=周日 … 7=周六（Quartz 习惯）
J-2 扩展:
  日:  L（月末）/ LW（本月最后一个工作日）/ L-n（月末前 n 天）/ nW（离 n 号最近的工作日，跨月取本月一侧）
  周:  nL（每月最后一个周 n）/ n#m（每月第 m 个周 n）；单独 L = 7L（每月最后一个周六）
  年:  第 7 字段可选（1970-2099，区间/列表/步进；缺省或 * 不限）
  特殊语义与同字段普通值 OR（如 1,15,L）；日与周字段仍为 AND（其一应为 ?）
nextFireTime: 年→月→日→周→时→分→秒 逐字段跳跃递进，未命中字段进位并把更小字段清零
防死循环:   5000 次迭代上限（如 2 月 30 日不可能表达式）；未命中返回 -1
```

> **三端一致（2026-11-07 已对齐）**：本表语义 **Java / Go / Rust 三端同一套实现**（含 `L`/`LW`/`nW`/`nL`/`n#m`
> 与第 7 字段「年」）。**日/月的名字（`MON`/`JAN`）三端都不支持**（Java 亦然——它只认数字）。
> 跨端对照用例：Java `CronExpressionTest#quartzExtensionsCrossEnd` 与 Go `TestCronQuartzExtensions` /
> Rust `cron_quartz_extensions` 用**同一批**输入，三端殊途同归。

## 5. 交易声明与脚本上下文

### transaction.yaml

```yaml
main: main.groovy
entry: execute
schedule:
  cron: "0 0 2 L * ?"      # 三选一；L=月末（J-2 扩展见 §4）
  # cron: "0 0 2 ? * 6#3"  # 每月第三个周五；可带第 7 字段年
  # fixedRate: 60          # 秒
  # fixedDelay: 30
  enabled: true
```

JobTransaction **不设** cmdId/routeKey/port/codec（无路由概念）。

### 脚本上下文

```groovy
void execute(JobRequestContext request, JobResponseContext response) {
    def count = request.getAttribute("fireCount")     // 第几次触发
    def name  = request.getHeader("job")
    // 对外动作在脚本内实现，如: new URL("http://...").getText()
    response.setBody("job=$name fired #${count}")
}
```

JobRequestContext：payload 为空、`getPayloadText()=""`、clientIp="scheduler"、protocol="job"。

## 6. 测试

| 测试类 | 覆盖 |
|--------|------|
| CronExpressionTest | 字段语法 / nextFireTime 跳跃递进 / 周值映射 / 越界拒绝 / 不可能表达式防死循环 / **J-2 扩展**（L / LW / L-n / nW / nL / n#m / 年字段 / 组合语义 / 非法语法拒绝） |
| JobIntegrationTest | TempDir 构造任务 zip → 扫描 → 调度 → 真实等待断言执行次数 / enabled=false 不执行 / 签名重建 |

## 7. 已知限制与改进方向

| # | 限制 | 影响 | 改进 | 优先级 |
|---|------|------|------|--------|
| J-1 | 单进程调度（重启丢 fireCount、无分布式锁） | 重复部署会双触发 | 文档化单实例约束；如需分布式加 DB 锁（场景驱动） | 文档化 |
| J-2 | ~~cron 不支持 L/W/#/年~~ **已解决** | — | 已支持：日 L/LW/L-n/nW、周 nL/n#m（含单独 L=7L）、第 7 字段年（1970-2099）；见 §4 | — |
| J-3 | ~~触发线程池固定 `max(2, CPU/2)`~~ **已解决** | — | 已配置化：`hermitix.jobServer.threads`（触发/执行线程各一个池，默认 `max(2, CPU/2)`）。**2026-11-07**：Go/Rust 也读**同名配置**（用信号量限任务脚本并发——机制不同、上限语义等价） | — |
| J-4 | ~~任务脚本在调度线程跑，死循环会卡住自身调度~~ **已解决** | — | 触发/执行**双池**（`job-fire`/`job-exec`）：调度只提交、脚本在执行池跑；`running` 标记跳过重叠触发（Groovy 无法强杀，只保调度不被拖住）；见 `JobScheduler` | — |
| J-5 | ~~cron 三端能力不一~~ **已解决** | — | **2026-11-07 三端对齐**：Go `cron.go` / Rust `job.rs` 都补了 Quartz 子集（日 `L`/`LW`/`L-n`/`nW`、周 `nL`/`n#m`、第 7 字段年），与 Java 同一套语义（跨端对照用例见 §4 注）。**名字（`MON`/`JAN`）三端都不支持**（Java 亦然） | — |
