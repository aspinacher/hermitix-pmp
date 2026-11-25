# Java 版脚本形态：jar 包 + Groovy 压缩包

> 状态：v1.0（2026-11-10 设计，尚未实施）
> 上级：`docs/12-Java-Rust实现方案.md`（双轨方案）、
> `docs/20-Java版实施计划.md`（本分支实施计划）
> 用户要求：Java 版压测脚本以 **jar 包** 与 **Groovy 脚本压缩包** 两种形态存在。

## 1. 两条形态的定位

与 Go 版"三种方言"（Lua / YAML / Go）的对应关系：

| 用户要求 | 对应 Go 版 | 定位 |
|---|---|---|
| **jar 包** | Go 方言（编译期内联） | 强类型、复杂逻辑、可依赖第三方库 |
| **Groovy 脚本压缩包** | Lua 方言 + YAML 方言之间 | 快速写、随手改、能调 Java 生态 |

**为什么 Groovy 而不是继续用 Lua**：Java 侧跑 Lua 的桥接已经验证可行
（`java/src/main/java/com/bb_docs/hermitix/load/LuaCoroutineGate.java`，阶段 1 闸门），
但 Lua 方言的历史包袱在 Java 上会被放大——`gopher-lua` 在 Go 里是
原生实现，而 Java 侧的 luaj 是另一个实现，行为差异要重新对齐一遍。
Groovy 跑在 JVM 上，**能直接调 Java API、与 jar 形态共享同一套 `api.Api`**，
方言间的分歧比 Lua/Java 小一个量级。

## 2. 实测：两种形态都能跑（结论先立，依据随后）

| 事实 | 实测值 |
|---|---|
| Groovy 当前稳定版 | **6.0.0**（`org.apache.groovy:groovy`） |
| 单 jar 能否独立解释执行 | **能**，无额外依赖（不再需要 `groovy-json` 等可选包） |
| Groovy 核心 jar 体积 | **8.93 MB**（压缩后 7.83 MB class / 5402 个类） |
| jar 形态加载路径 | `URLClassLoader` + 反射，**通过** |
| jar 包体积（示例脚本） | 852 字节 |

### 2.1 8.93 MB 裁不动（实测，别抱幻想）

体积按子系统拆开：

| 子系统 | 类数 | 压缩后 | 占比 |
|---|---|---|---|
| `groovy`（编译器 + 运行时核心） | 3659 | 4.88 MB | **60.9%** |
| `unicode` | 2 | 0.55 MB | 6.9% |
| `runtime` | 346 | 0.47 MB | 5.9% |
| 顶层杂项 | 228 | 0.37 MB | 4.7% |
| `parse` | 164 | 0.25 MB | 3.1% |
| `codegen` / `tree` / `tool` / `gui` … | — | 各 ≤1.7% | — |

**试裁 `gui`/`tools`/`swing`/`test`/`mock` 后：8.93 MB → 8.89 MB，省 0.5%。**
裁剪后脚本仍可正常执行（含闭包、`collect`、字符串拼接）——所以不是裁错了，
是这些包本来就小。**体积的大头是 Groovy 编译器本身，不可裁。**

结论：**要 Groovy 就得接受约 9 MB**，不存在"只带解释器"的轻量分发形态。

### 2.2 交付代价（如实记）

Groovy 这 8.93 MB 是**必须随包分发**的——与 docs/12 §2.2 记的
"Java 部署代价"叠加：

| 形态 | 交付物 |
|---|---|
| JRE + jar + groovy.jar | 每台执行机装 JRE（21+）；9 MB 随脚本引擎走 |
| GraalVM 原生镜像 | 把 Groovy 一起编进去，构建分钟级 |

**这不是反对 Groovy 的理由，但必须写进部署文档**：
用户如果只要 Go 版那条"一个 exe 拷过去就能跑"的体验，
Java 版给不了同等体验——这是语言选择自带的，不是实现问题。

## 3. jar 包形态：契约

### 3.1 目录约定

```
scripts/
  order.jar          # 编译产物，丢进来即被识别
  login-groovy.groovy    # 或 .zip（压缩包，见 §4）
```

按 `go.mod` 的既有约定（CLAUDE.md 规则 6），Java 侧源码放 `java/`，
**脚本产物放 `scripts/`**——不混进 `java/src/`。

### 3.2 脚本侧接口

jar 里的类实现一个接口（与 Go 版的 `script.Script` 对齐）：

```java
package demo;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;

public class Demo implements Script {
    private String token;   // 实例字段：每个虚拟用户一份

    public void init(Context ctx, Api api) { /* 同 Go 版语义 */ }
    public void action(Context ctx, Api api, int iteration) { }
    public void end(Context ctx, Api api) { }
}
```

**入口类的指定方式**（三选一，按用户要求"尽量减少配置"）：

1. jar 的 `Main-Class` manifest 项（推荐，`jar` 工具默认会写）；
2. `hermitix.script` manifest 项（显式，避免与可执行 jar 混淆）；
3. 目录内唯一实现类时免指定。

### 3.3 加载与隔离

- `URLClassLoader` 命名加载（`new URLClassLoader("hermitix-load-script", ...)`），
  **不用系统类加载器**：否则脚本的依赖会与引擎的依赖互相污染，
  而压测脚本动辄引 `httpclient`/`json` 这类同名不同版本的库。
- 每个虚拟用户**一个脚本实例**（字段存 token 这类跨迭代状态），
  见 Go 版 `examples/go/demo/demo.go:26` 的注释——
  "共享会让用户之间读到彼此的 token，压测数据全脏"。
- 沙箱：脚本能调 `api.Api` 的全部能力，**不直接给 `System.exit` /
  `Runtime.exec` / 任意文件读写**。这与 Go 版 Lua 沙箱（docs/03 §8.1）
  是同一条约束，只是 Java 侧的逃逸手段更多（反射可达 `setAccessible`）。

## 4. Groovy 脚本压缩包形态

### 4.1 为什么是"压缩包"而不是单文件

单个 `.groovy` 文件在多脚本共享工具类时不够用（Groovy 支持一个文件
多个 class，但共享逻辑仍需第二个文件）。压缩包让"一个目录一个脚本"
保持可分发：

```
login-mix.zip
  Script.groovy      # 入口：实现 Script 的三个方法
  helpers.groovy     # 同包内共享函数
```

**与 Go 版 YAML 的 `script.path` 对齐**：YAML 也是"一个文件"，
但压缩包形态下引擎展开到临时目录后再按约定找入口。

### 4.2 展开位置

按 Go 版的教训选**可执行文件同级**而不是工作目录
（`pkg/proto.LoadPlugins` 的注释：否则 `cd` 到别处跑就找不到）。
Groovy 压缩包同理：展开到 `<exe>/scripts/.expanded/<name>/`，
退出时清理——**不清理的后果是临时目录越攒越多**
（`internal/scriptbuild` 的 `.hermitix-load-build` 就是靠 `defer RemoveAll` 收口的）。

### 4.3 Groovy 与 jar 形态共享什么

两者最终都是"Java 类 + `api.Api`"，差别只在**编译时机**：

| | 编译时机 | 库存档 |
|---|---|---|
| jar | 用户本地 `javac` | 二进制 |
| Groovy | 引擎启动时 `GroovyShell.evaluate` | 源码 |

**共享的部分**：`Script` 接口、三段生命周期语义、沙箱、指标口径。
**不共享的部分**：Groovy 脚本第一次执行有编译开销
（`GroovyShell` 内部转 class），必须在启动期预热而不是第一轮迭代时
才编——否则第一轮 TPS 会低一截，而那会被误读成"SUT 慢"。

## 5. 与 Go 版指标口径的一致性（阶段 3 的核心验收）

两种新形态**不新建指标口径**：`composeMs/netMs/processMs`、
事务、错误六分类、SLA 判定全部沿用 Go 侧已验证的实现
（`internal/metrics`、`internal/sla`）。否则会出现
"GUI 的 TPS 和 CLI 的不一样"——压测工具最致命的问题（docs/15 §4.2）。

## 6. 当前进度

| 项 | 状态 |
|---|---|
| Groovy 单 jar 独立执行 | ✅ 实测（6.0.0，8.93MB，无额外依赖） |
| jar 形态加载（URLClassLoader + 反射） | ✅ 实测 |
| `Script` 接口定义 | 未做 |
| Groovy 压缩包展开与入口发现 | 未做 |
| 沙箱（Java 侧逃逸面） | 未做，风险高于 Lua |
| 阶段 3 指标比对 | 未做 |
| 部署代价写进文档 | 未做（8.93MB 必须随包） |
