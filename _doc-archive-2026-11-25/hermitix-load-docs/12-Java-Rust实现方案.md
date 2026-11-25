# Java / Rust 实现方案

> 状态：v1.0（2026-11-09）
> 前置：`10-语言重构评估.md`（不建议重写，本文是"若必须迁"的执行方案）、
> `11-目录规划.md`（目录与包映射）。
>
> 三个前提约束：
> 1. **保留 Go 开发方向**——Go 版是主线，本文方案是并行实现；
> 2. **验收标准是"同一场景、同一指标"**——不是"能跑通"；
> 3. 迁移过程中 Go 版始终保持可交付。

---

## 1. 核心难点：三个包必须重新设计

迁移工作量的大头不是"翻译代码"，是这三个包在新并发模型下**没有等价物**。

### 1.1 `internal/rendezvous`（281 行，集合点）

**Go 实现依赖**：`sync.Mutex` + `chan struct{}` 做代际唤醒。

| 语言 | 等价物 | 坑 |
|---|---|---|
| **Java** | `ReentrantLock` + `Condition` | 直接可用；JDK 21 也可用 `Phaser` |
| **Rust** | `tokio::sync::Notify` + `Mutex` | `Notify` 不缓冲信号，必须用 `Notified` future 持有锁外——写法与 Go 差异大 |

**Java 方案**（推荐，风险最低）：

```java
class Point {
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition released = lock.newCondition();
    private int expected, waiting;
    private long generation;
    private volatile boolean stopped;

    int await(Duration timeout) {
        lock.lock();
        try {
            long gen = generation;
            if (++waiting >= expected) {
                waiting = 0; generation++; released.signalAll();
                return OK;
            }
            // Condition.await 有纳秒级超时，与 Go 的 timer 等价
            if (!released.await(gen == generation ? nanos : 0, TimeUnit.NANOSECONDS))
                return TIMEOUT;
            return stopped ? STOPPED : OK;
        } finally { lock.unlock(); }
    }
}
```

**验收点**：代际语义必须一致——`13-迁移验收.md` 会有专门用例
（慢一拍的用户不能被下一批带走）。

### 1.2 `internal/pipeline`（400 行，三段流水线）

**Go 实现依赖**：goroutine 阻塞在 channel 上，`Submit` 挂起/恢复；
排干式停止靠 `select` + 关闭 channel。

| 语言 | 等价物 | 坑 |
|---|---|---|
| **Java** | 虚拟线程 + `BlockingQueue` | **synchronized 块内阻塞会 pinning 载体线程**——若在锁内 `queue.take()`，虚拟线程退化。必须用 `ConcurrentLinkedQueue` + `LockSupport.park` 或纯 `BlockingQueue`（其锁实现已对虚拟线程优化） |
| **Rust** | `tokio::spawn` + `mpsc` | **`api.Think(ms)` 必须 `tokio::time::sleep().await`** —— 这会改变脚本契约的形状 |

**关键决策：Java 的会话是否也要虚拟线程？**

推荐：**发送段用平台线程（IO 密集但数量受 `pool.workers.send` 限制），
组装/处理段用虚拟线程**。理由：发送段数量小、可用 `Executors.newFixedThreadPool`，
避免虚拟线程在 socket 读上的 pinning 风险；组装段才是"几千个"的那个，
虚拟线程的收益在这里。

**Rust 的契约变更**（必须写进文档，是 breaking change）：

```rust
// Go:  fn Think(ms int)                      —— 阻塞
// Rust: async fn think(&self, ms: u64)       —— 需要 .await
```

这意味着 **Lua 协程桥接要重做**：`gopher-lua` 的 `Yield` 天然配合阻塞调用，
而 Rust 侧需要 `mlua` 的 async 特性（`AsyncParent`/`yield` 到 executor），
生态成熟度显著低于 Go。

### 1.3 `pkg/lua`（435 行，Lua 运行时 + 协程桥接）

这是**最大的风险点**，单独一节。

| 语言 | 方案 | 状态 |
|---|---|---|
| **Java** | `luaj`（JSR-223 兼容）或 `luaj-jse` | 可用；但 `Yield`/`Resume` 跨 Java 调用边界无保证，需自行验证 |
| **Rust** | `mlua` | 可用；`Lua::异步` 支持存在，但 coroutine resume 的坑需 spike |

**必须在迁移第一阶段验证的 3 个行为**（正是 `pkg/lua/spike_test.go` 已验证的）：

1. Lua 协程内 `yield`，外层（Java/Rust）能收到值；
2. 外层恢复后续执行，且局部变量状态保留；
3. `api.http()` 这种"调用 Go→阻塞→返回"的形状在协程内可行。

**这 3 条任一不成立，该语言的迁移方案就不成立。**

---

## 2. Java 实现方案

### 2.1 技术选型

| 组件 | 选型 | 理由 |
|---|---|---|
| 运行时 | **JDK 21+**（虚拟线程） | 没有虚拟线程则并发模型成本翻倍 |
| HTTP 客户端 | `java.net.http.HttpClient`（JDK 11+） | 标准库、支持 HTTP/2、虚拟线程友好 |
| WebSocket | JDK 原生 `HttpClient.newWebSocketBuilder()` | 避免第三方依赖 |
| YAML | SnakeYAML | 事实标准 |
| Lua | luaj | 见 §1.3，需先验证 |
| 构建 | Gradle + 应用插件（或 GraalVM 原生镜像） | 单二进制是硬要求 |

### 2.2 部署形态的代价

**这是 Java 方案最大的隐性成本**：压测引擎需要**单二进制分发**到多台负载机。

| 方案 | 代价 |
|---|---|
| JRE + jar | 每台机装 JRE；版本管理负担；`hermitix-load-agent.sh` 壳包装 |
| GraalVM 原生镜像 | **构建分钟级**；反射需配置；**luaj 的原生镜像兼容性需单独验证**；内存占用不一定更小 |

**判断**：Java 方案的部署代价是实质性的。若分布式压测只需 3 台以内执行机，
JRE 方案可接受；若要下发到几十台临时容器，GraalVM 的构建复杂度会拖垮迭代。

### 2.3 GC 对指标的影响（必须实测）

虚拟线程不解决 GC 停顿。**P99 毛刺**是压测报告的公敌。

验证方法（写入 `13-迁移验收.md`）：
```
同一 scenario.yaml，Go 版与 Java 版各跑 10 分钟，
比对 P99 的分布形态——不是均值，是 §99.9 分位的形态。
若 Java 版出现规律性尖峰（与 GC 周期吻合），则判定"指标不可信"。
```

缓解手段（若必须用 Java）：ZGC（亚毫秒停顿）+ 预分配大堆。

---

## 3. Rust 实现方案

### 3.1 技术选型

| 组件 | 选型 | 理由 |
|---|---|---|
| 异步运行时 | `tokio` | 事实标准 |
| HTTP | `reqwest` 或 `hyper` | — |
| WebSocket | `tokio-tungstenite` | — |
| YAML | `serde_yaml` | — |
| Lua | `mlua` | 见 §1.3，需先验证 |
| 构建 | cargo | — |

### 3.2 契约 breaking change（必须提前告知）

`api.Api` 的部分方法是阻塞的（`Think`、`Rendezvous`），Rust 下必须 async：

```rust
#[async_trait]
pub trait Api: Send + Sync {
    fn http(&self, step: &str, req: HttpRequest) -> Result<Result_, Error>;
    async fn think(&self, ms: u64);
    async fn rendezvous(&self, expected: usize) -> Result<(), Error>;
}
```

**影响面**：
- **Lua 侧 API 形状**：`api.think` 从"阻塞调用"变成"需要等待"——
  而 Lua 是单线程协程模型，`mlua` 的 async 支持要保证 `api.think()`
  在 Lua 里仍是同步语义（内部 park 当前 coroutine）。**需验证可行性**。
- **Go 方言脚本**：Go 脚本也会受影响（`Api` 接口变了）。
- **文档与示例**：全部脚本示例要改。

**判断**：Rust 方案的契约变更成本高于表面所见——它触及最外层的
用户体验（脚本写法），而不只是内部实现。

### 3.3 Rust 的真实收益

诚实地说：**性能收益在压测引擎上体现不出来**。

引擎的瓶颈是 SUT 与网络，不是自身 CPU。Rust 的优势（无 GC、零成本抽象）
在这里没有对应场景。它的真实收益只剩**内存占用更低**与**无 GC 停顿**——
而后者 Go/ZGC 组合也能达到可接受水平。

---

## 4. 双轨并行方案（唯一推荐路径）

不是"重写完再切换"，而是**两个实现同时活着，用指标比对验收**。

```
阶段 1（2 周）契约固化与验证
  ├── 把 docs/01-09 收敛成 contract/ 下的正式契约
  ├── 在新语言里跑 §1.3 的三个 Lua 协程验证（**不通过则终止**）
  └── 输出：契约文档 + 验证结论

阶段 2（3-4 周）最小闭环
  ├── 新语言实现：metrics + throttle + http 驱动 + scriptrt + terminal 报表
  ├── 目标：同一份最小 scenario.yaml 能跑出终端报表
  └── 产出：可执行的 hermitix-load-<lang>

阶段 3（2-3 周）指标比对（核心验收）
  ├── 同一 scenario.yaml 同时跑 Go 版与新版本
  ├── 比对：TPS、P50/P95/P99、错误分类计数、事务次数
  ├── 判定标准：误差在 5% 内且分布形态一致
  └── **不通过则说明某实现的指标口径错了，必须修**

阶段 4（2-3 周）功能补齐
  ├── 按 docs/03-08 逐包对照补齐
  └── 每包补完即跑阶段 3 的比对

阶段 5 切换
  ├── 新语言覆盖率与 Go 版持平时，把 Go 版标记为"参考实现"
  └── Go 版保留在仓库（历史与对照价值），不再演进
```

**总周期估计**：Java 9-14 周，Rust 12-18 周（协程验证风险）。

### 4.1 阶段 3 的比对才是真正的验收

**"能跑通"是最低标准，不是验收标准。** 两个实现对同一场景必须产出
可解释的等价指标，否则就是没迁完。

具体做法由 `13-迁移验收.md` 承载：固定一个确定性场景（mock server 固定
50ms 延迟、0% 错误、fixed 100 TPS），两个实现的 P95 应落在同一区间。

---

## 5. 我的建议

**如果组织没有硬性语言要求：维持 Go，不要启动迁移。**

因为：项目当前所有瓶颈都是功能性的（HTML 报表、Go 方言、更多协议驱动），
语言迁移不解决其中任何一个，反而会把功能债变成语言债+功能债。

**如果组织有硬性要求（如合规指定 Java）：**
- 走 §4 双轨方案，**先花两周做阶段 1 的 Lua 协程验证**——
  那不通过就该带着证据去谈，而不是硬迁；
- 优先 Java 而非 Rust：契约变更更小（Java 可保持阻塞式 API），
  代价在部署与 GC；
- Rust 只在"内存/延迟有硬指标"时考虑，且要接受脚本写法的 breaking change。

---

## 6. 附：Go 版为什么反而是当前最优

三条，都是本项目特性决定的：

1. **虚拟用户模型**：几千个 goroutine 各持长连接，`api.Think` 直接
   `time.Sleep`——这个模型在 Java 要虚拟线程+警惕 pinning，在 Rust 要全库 async；
2. **Lua 协程桥接**：`gopher-lua` 的 `Yield/Resume` 跨 Go 调用边界已验证稳定
   （`pkg/lua/spike_test.go`），这是"脚本在 api.http 处挂起"的基石，
   Rust 侧无等价保证；
3. **单二进制 + 快速迭代**：构建秒级，符合"适度验证"的工程节奏。
