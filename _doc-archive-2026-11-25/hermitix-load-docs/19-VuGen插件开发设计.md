# VuGen 式插件开发与免重编扩展

> 状态：v1.3（2026-11-10）结论回到 C ABI；go-plugin 已评估并否决
> 需求：建立**类 LoadRunner VuGen** 的能力——能开发、编译压测脚本，
> 也能开发协议插件。三条硬约束（2026-11-10 用户明确提出）：
>
> 1. **GUI 要跨平台，且跨平台布局尽可能保持一致**
> 2. **协议插件开发尽量少配置，最好把产物放到对应位置就自动识别**
> 3. **新增插件不能硬编码，不能要求项目本体重新编译**

这份文档记的是"机制选型与实测结论"，不是实施计划。

## 0. 修订记录：结论反复三次，过程留档

按时间顺序，免得读者照着已作废的结论做事：

| 版本 | 结论 | 为何作废 |
|---|---|---|
| v1.0 | 唯一可行是 C ABI DLL + LoadLibrary | 没考虑 go-plugin |
| v1.1 | 插件要引擎能力只能"A 自建 / B 下沉本地服务"分层 | go-plugin 用 gRPC 传递 Go 接口，"传不了 Go 对象"这个前提对它不成立 |
| v1.2 | Windows 用 go-plugin、linux 用原生 plugin 的双轨 | 原生 plugin 在 linux 上也要 cgo，双轨不成立 |
| v1.3（当前） | **回到 C ABI DLL，不引入 go-plugin** | go-plugin 要把依赖从 22 个 module 推到 43 个（缓存 1GB），与绿色交付冲突 |

**修正后的准确表述**：`Deps map[string]any` 对 C ABI 无解 —— 这条**成立**，
所以 §3.5 的分层设计本身没错。go-plugin 确实能绕开它，但那要用
43 个 module 换；两害相权，本项目选零依赖那条，于是 §3.5 的分层
重新变成有效设计。**结论的反复过程本身值得留档**：它证明
"技术上更优"与"本项目更合适"是两回事。

## 1. 三条约束各自否决了什么

把约束逐条套到候选方案上，答案很干净：

| 方案 | 跨平台 | 免重编 | 少配置 | 结论 |
|---|---|---|---|---|
| **当前：`proto.Register` 静态注册** |   | ❌ **要改 `cli.go` 加导入并重编引擎** | ❌ | 就是约束 3 要消灭的形态 |
| **Go 原生 plugin** | — |   |   | **两平台都不可行**：Windows 不支持，linux 要 cgo |
| **WebView2 原生窗口** | ❌ 仅 Windows | — | — | 违反约束 1 |
| **Web（现行）+ C ABI 插件** |   |   |   | **三条全中（v1.3 最终选它）** |

### 1.1 关键实测：Go 原生 plugin 两平台都不可行

```
$ go build -buildmode=plugin -o plug.dll plug.go          # GOOS=windows
-buildmode=plugin not supported on windows/amd64

$ GOOS=linux go build -buildmode=plugin -o plug.so plug.go
-buildmode=plugin requires external (cgo) linking, but cgo is not enabled
```

Windows 是"根本不支持"，linux 是"要 C 工具链"。两种失败，
同一个结论：**它要求目标环境有 C 工具链**，而
`CGO_ENABLED=0` 单文件交付正是为了不依赖目标环境。

（GTK4 那行从本表删掉了：它是 GUI 选型问题不是插件问题，
且与本表的三列不对应。结论见 docs/15 §5.4。）

### 1.2 但 C ABI DLL 走得通（已实测）

`plugin` 包不可用，不等于 DLL 机制不可用。用 MinGW 编一个导出 C 函数的
DLL，纯 Go 宿主（`CGO_ENABLED=0`）加载并调用它——**成功**：

```
$ gcc -shared -o plug.dll plug.c      # 成功，44KB
$ go test -run TestHostCanLoadPluginDLL
  纯 Go 宿主跨 C ABI 调用插件 DLL 成功
```

调的是 `LoadLibrary` + `GetProcAddress` + `syscall.Syscall`
（`golang.org/x/sys/windows`，纯 Go，不引入 cgo）。

**这就是满足三条约束的机制**：
宿主扫一个目录 → `LoadLibrary` 每个 DLL → 按约定函数名取地址 → 调用。
插件方只交付一个 DLL，丢进目录即被识别；引擎不用改一行、不用重编。

## 2. 契约怎么定

`Driver` 接口（`pkg/proto`）已经有 `Name/Open`，
`Session` 有 `Do/Close`。C ABI 不能直接传 Go interface，
所以插件侧契约要**压平**成一组平函数。

**要传出去的东西**：请求（`any`，插件自定义结构）、响应、错误。
**最省事且跨语言安全的做法**：不走 C 结构体，走**JSON over 内存**。

```c
/* 插件侧：每个驱动导出这三个函数（名字固定，宿主按名查找） */
const char* hermitix_driver_name(void);
void*        hermitix_driver_open(const char* config_json);   /* 返回句柄 */
const char*  hermitix_driver_do(void* handle, const char* request_json);
void         hermitix_driver_close(void* handle);
```

- `config_json` / `request_json`：宿主把场景配置与请求序列化成 JSON 字符串
- 返回值：**也必须是 `const char*`**，且由**插件用 `malloc` 分配、
  宿主用一个导出的 `hermitix_driver_free(char*)` 归还**——
  否则跨 DLL 边界用不同的 CRT `free` 会崩（这是 C ABI 最经典的坑）

**为什么用 JSON 而不是 C struct**：
三种方言的请求形态完全不同（HTTP 要 method/url/headers，TCP 要 length-prefix，
WS 要 frame type）。docs/08 §3.1 已经为 `req any` 这个决定写过理由
"抽象出一个公共结构只会得到一个全是可选字段的累赘"——
C ABI 上同理，压成 JSON 是同一个决定。

## 3. 目录约定：放到即识别

```
hermitix.exe
plugins/
  mydriver.dll          # 丢进来就认，不改配置
  another.dll
```

宿主启动时扫 `./plugins/*.dll`（相对可执行文件，**不是相对工作目录**——
否则 `cd` 到别处跑就找不到插件了），逐个 `LoadLibrary`，
取 `hermitix_driver_name` 读出名字注册进 `proto` 的表。

**冲突处理**：重名必须拒绝并说明"哪个 DLL 与内置驱动重名"，
不能静默覆盖——那会让其中一个驱动莫名不生效，极难排查。
（`proto.Register` 现在重名直接 panic，插件路径上要降级成"拒绝这个插件 +
继续"，不能因一个坏插件让引擎起不来。）

**加载失败隔离**：一个 DLL 加载失败（依赖缺失、ABI 不匹配）只记错误并跳过，
**不影响其余插件与内置驱动**。

## 3.5 核心问题：插件需要引擎能力时怎么办

> **本节已作废**（保留是为了让读者看到推理过程）。
> 它假设"插件收不到引擎的 Go 对象"，据此设计 A/B 分层。
> §3.6 实测 go-plugin 用 gRPC 传 Go 接口，那个前提对它不成立，
> 所以分层整体不需要，照它做会白造一套本地服务。


用户问得准："如果插件的协议也遇到 http 协议那样的问题要怎么解决。"
这不是边缘情形，**这是决定插件能不能真正可用的分水岭**。

### 问题是什么

`SessionConfig.Deps` 是 `map[string]any`，设计意图就是"让驱动拿到引擎的
真实对象"（`httpdriver` 靠它拿 `*httpclient.Client`，为了连接池复用与
按用户 Cookie 隔离）。这个设计对**内置驱动**完全正确。

但 **C ABI 只能传字符串**。一个 `plugins/mydriver.dll` 收不到
`*httpclient.Client`。所以"插件需要引擎能力"这件事，
用 `Deps map[string]any` 是无解的。

### 三条路与取舍

| 路 | 做法 | 代价 |
|---|---|---|
| **A. 插件自建能力** | 插件自己管连接池/会话，不依赖引擎 | 失去跨驱动共享的连接池；**连接复用率这个指标对插件驱动恒 0** |
| **B. 引擎把能力下沉成服务** | 引擎在宿主进程内起一个本地服务（TCP/命名管道），插件通过它复用连接池 | 多一层 IPC；但**指标与复用率保住**，且插件仍是纯 C ABI |
| **C. 插件做成同 module 的 Go 包** | 不走 DLL，走 `script build` 那套"生成 main + import 用户的包" | 免重编这个要求就没了（要重编 agent） |

**B 是唯一同时满足三个约束的路**，但它明显比 A 重。

### 建议：分层能力，不强行统一

不是每个驱动都需要引擎能力。按需要分两层：

- **自包含协议**（TCP 长连接、WebSocket、自定义二进制帧）→ 走 A，
  插件自己管连接。这类协议的"连接复用"本来就没有共享价值——
  一个用户的 WS 连接凭什么给另一个用户用？
- **需要共享传输能力的协议**（HTTP 及一切 HTTP-based 的）→ 走 B，
  引擎把 `Do(userID, step, req)` 变成一个本地服务暴露出去。

**关键判断**：A 的代价（复用率指标 0）对第一层协议**不构成损失**，
所以没必要为了统一而给所有插件套上 B。

**具体做法**：引擎宿主进程起一个**本地监听**（仅回环、仅本机），
协议是"JSON in / JSON out"，暴露三个操作：
`open(config)` / `do(handle, request)` / `close(handle)`。
插件把请求发给这个本地服务，由引擎的真实 `*httpclient.Client` 执行，
于是连接池、Cookie 隔离、复用率统计**全部沿用到插件驱动上**。

这不引入新的机制类别——引擎本来就有 sink 回传、Controller 通信这些
HTTP 面，多一个本地服务不增加架构复杂度。

**落地顺序**：先把 A 跑通（自包含协议的插件——那是多数新协议），
B 作为第二阶段。因为 B 的收益只在 HTTP-based 插件上体现，
而那些协议现在用静态注册也能工作。

## 3.6 go-plugin（HashiCorp）：实测结论，以及双轨方案为何不可行

用户问"go-plugin 能解决吗"，又问"Windows 用 go-plugin、linux 优先用原生
plugin 是否可行"。两条都实测了。

### 3.6.1 go-plugin 满足硬约束（已实测）

| 验什么 | 结果 |
|---|---|
| `CGO_ENABLED=0` 下编译宿主 | **PASS**（编出并运行成功） |
| 依赖里有没有 cgo 包 | **0 个**（`go list -f '{{.CgoFiles}}' -deps` 全空） |
| 传递依赖数 | 352（gRPC 走 `internal/grpcmux`） |
| 新增 module 数 | 43 |
| Windows 上能否用 | 能（它的设计目的正是绕开 Go plugin 的 Windows 限制） |
| 能否传 Go 对象 | **能**——跨进程走 gRPC，接口层直接传 |

**关键价值**：它跨进程传 Go 接口，所以 `Deps map[string]any`
那条路对它是通的——**§3.5 里"A 自建 / B 下沉本地服务"的分层设计
是为 C ABI 量身造的，对 go-plugin 不再需要**。插件可以像内置驱动一样
直接拿 `*httpclient.Client`，连接池复用与复用率指标全部保住。

### 3.6.2 但"linux 优先用原生 plugin"这条走不通（已实测）

```
GOOS=linux CGO_ENABLED=0 go build -buildmode=plugin
→ -buildmode=plugin requires external (cgo) linking, but cgo is not enabled

GOOS=linux CGO_ENABLED=1 go build -buildmode=plugin
→ # runtime/cgo  （本机没有 linux 的 C 工具链）
```

**原生 plugin 在 linux 上同样要 CGO。** 这与 Windows 上"不支持"是
两个不同的失败，但结论一样：它要求"目标平台有 C 工具链"，
而本项目 `CGO_ENABLED=0` 的单文件交付恰恰是为了**不依赖目标环境**
（docs/19 §5）。装了 GTK4 之后 gcc 是有了，但那是**开发机**的 gcc，
交叉编译 linux 时没法用；linux agent 带到目标机更不能要求人家装 gcc。

**所以双轨不可行**：原生 plugin 这一轨在任何平台都不满足硬约束。
要么全走 go-plugin，要么全走 C ABI。

### 3.6.3 net/rpc 路径能走，但省不掉 grpc（实测）

本想"go-plugin 只走 net/rpc，把 grpc/protobuf 那串依赖省掉"。
两条都测了，结论比预期更死：

1. `plugin.NetRPCPlugin` **不是公开符号**（v1.8.0 只有
   `GRPCPlugin` 与 `NetRPCUnsupportedPlugin`）。但 net/rpc 路径
   **本来就不需要那个符号**——它只要自己实现 `plugin.Plugin`
   的 `Server(*MuxBroker)/Client(*MuxBroker, *rpc.Client)` 两个方法，
   用 `client.Call("Plugin.XXX", ...)` 手写桩（go-plugin 自带的
   `examples/basic` 正是这个形状，**不需要 protoc**）。
   照它写，`CGO_ENABLED=0` 下编译运行通过。
2. **但 grpc 依赖仍然被拉进来**：实测走 net/rpc 路径，
   `go list -m all` 还是 43 个 module，`google.golang.org/grpc` 与
   `github.com/golang/protobuf` **都在**。原因是 go-plugin 包自身
   import 了 gRPC（`internal/grpcmux`），与你走哪条路无关。

**结论**：net/rpc 路径能省掉"写 protoc 生成代码"这件事（这是真实收益），
但**省不掉 43 个 module**。所以"为了省依赖而选 net/rpc"这个动机不存在，
选它的理由只剩"不用装 protoc、不用维持 .proto 文件"。

### 3.6.4 最终结论：技术可行，但与"绿色交付"冲突，故不采用

go-plugin **技术上满足三条硬约束**（§3.6.1 全 PASS），这点毫无疑问。
真正的否决理由来自本项目自己立的目标：

| 维度 | 实测 |
|---|---|
| 当前 module 数 | 22 |
| 引入 go-plugin 后 | **43**（+21） |
| 模块缓存体积 | 12 条目 → **1 GB** |
| 能否用 net/rpc 省掉 grpc | **不能**（库内部依赖，与走哪条路无关，§3.6.3） |

**冲突在哪**：绿色版/无网一键安装要求交付物**自包含**。
43 个 module 意味着要么目标机能访问代理、要么随包分发 1GB 依赖树
（`go mod vendor`）。这与"CGO_ENABLED=0 单文件"这条现有优势正相反。

而且这个代价买来的能力（跨进程传 Go 对象）**只有 HTTP-based 插件用得到**；
自包含协议（TCP/WS/自定义帧）压根不需要它——它们本来就没有可共享的
连接池。为少数场景把整个项目的依赖面翻倍，账算不过来。

**所以：不引入 go-plugin，回到 C ABI 方案。**
`pkg/proto/plugin.go` 的 C ABI 加载器保持为主路径（已落地并有测试）。

代价（要如实说清楚）：**C ABI 插件拿不到引擎的 `*httpclient.Client`**，
所以插件驱动的连接复用率指标为 0、Cookie 隔离要插件自己实现。
能接受这个代价的移植方向：HTTP-based 的驱动继续用内置静态注册
（它本来就在引擎里、有完整能力），插件机制服务的是**新协议**。

## 4. 跨平台与布局一致性

约束 1 否决了 WebView2（仅 Windows）。GUI 走现行 Web 方案：
`go:embed` 内嵌前端 + 本地 HTTP 服务，本身就是跨平台的，
且**布局天然一致**（同一份 HTML/CSS）。

这正是 docs/15 §5.2 选 Web 的理由，现在多一条更硬的理由：
它是三个方案里唯一同时满足"跨平台 + 免重编 + 少配置"的。

## 5. 交付形态

| 角色 | 拿到什么 | 要装什么 |
|---|---|---|
| 脚本使用者 | `.lua` / `.yaml` 文本 | 无 |
| Go 脚本使用者 | `script build` 产出的 exe | 无（Go 已内联进去） |
| 协议插件开发者 | 一个 exe（go-plugin 子进程） | Go 工具链（仅开发者） |
| 引擎使用者 | `hermitix.exe` + `plugins/` | **无**，`CGO_ENABLED=0` 单文件 |

## 6. 进度

| 事项 | 状态 |
|---|---|
| `plugins/` 扫描 + C ABI 装配 |   已落地（`pkg/proto/plugin.go`） |
| `Driver`/`Session` 适配 C ABI |   已落地（`plugin_windows.go`） |
| 端到端验证（现场编 DLL → 扫目录 → 注册 → 调用） |   `plugin_e2e_test.go` |
| 坏插件隔离（坏 DLL / ABI 不符 / 重名） |   已落地并有测试 |
| **wiring：宿主启动时真的调 LoadPlugins** |   已接进 cli.Run，真机验证插件被加载 |
| 一个真实示例插件 |   `examples/plugin/`：echo.c 六个导出函数 +
`plugin-demo.lua` + `scenario.yaml` + README（含三条契约与数据流图） |
| 示例插件的**负向验证** |   撤掉 DLL 后跑同一场景：**100% 错误 / 4 次 check_failed**。
这条很关键——否则"插件链路通了"可能只是场景太宽松，
0% 错误证明不了 `do()` 真被调用过 |
| 插件崩溃后重连 |   已落地（断一次重连救回，Close 后不重连，不无限重试） |
| 重连不泄漏插件侧句柄 |   本轮修掉：换新句柄前先归还旧的。判据是 open/close
计数差（撤掉修复实测 10 轮差 10，正好一轮漏一条） |
| VuGen 侧：脚本编辑/一键编译 |   三种方言齐了：
YAML 表单+YAML 双视图、Lua 纯文本编辑器+语法校验（含行号）、
Go 一键构建（`/build.html`，带仓库内路径约束） |
| `go mod vendor`（无网构建） |   已落地；并因此发现 linux 交叉编译当时是断的 |
| 示例的一键验证脚本 |   `tools/verify/verify_plugin_example（Go）`：现场编 DLL →
丢进 `bin/plugins` → 跑场景 → 断言"插件被加载 + 迭代 > 0 + 错误率 0"。
会自动去 `WinGet\Packages` 下找 gcc（portable 包不进 PATH） |

### 6.1 vendor 顺带挖出的 linux 断裂

`go mod vendor` 本是为了堵"无网构建"的洞，结果暴露一个更严重的问题：
**linux 交叉编译当时就是断的**。`plugin.go` 调用的
`isPluginFile`/`loadOne`/`driverOf` 只存在于 `plugin_windows.go`，
没有非 Windows 的对等实现，`GOOS=linux` 直接编译失败。

这个断在我写插件加载器那天就存在。没被发现的原因很典型：
**我只验证了自己关心的那个平台**（windows build + 单测全绿），
而 `tools/build/build.py cross` 从没跑过。

修法见 `pkg/proto/plugin_other.go`（`//go:build !windows`）：
 stub 返回"linux 暂不支持插件"而不是让 build 挂。写 dlopen 真实现
要 cgo 或 x/sys/linux 封装，那会破坏 linux agent 的单文件交付——
与 §3.6.4 刚记下的同一个代价，所以一期不做。

**教训**：加平台相关代码时，把"另一个平台能不能编"当成验收项，
而不是等它某天自己冒出来。

### 6.2 linux 侧现在真的能跑测试了（2026-11-10 补）

在此之前 linux 只有"编得过"：`GOOS=linux go vet ./...` 当时是**坏的**
（三个插件测试用 `pluginDriver` 却没加 build tag），而 `build.py cross`
只编生产代码，所以没人发现。修好之后又发现三类"Windows 上恒正确、
linux 上恒失败"的写法：

| 位置 | 偏见 |
|---|---|
| `pkg/proto/plugin_test.go` | 写死 `bad.dll` —— Linux 只扫 `.so`，断言 rejected 的用例恒失败 |
| `internal/scriptbuild` | 断言"产物名应有扩展名" —— Linux 上正确地不带 |
| `internal/cli` tray 测试 | 只验"原因应为空串"，没验"不可用时必须非空" |

`tools/verify/verify_linux.py` 用 daocloud 的 golang:1.27-alpine 把仓库挂进容器
跑单测（`docker.io` 在本机不可达）。它已接进 `regress_all.py`，
所以不会再沦为"加完没人记得跑"的孤立脚本。

**linux 侧现在 32 个包全绿**，包括 `plugin_linux_test.go` 钉住的那条：
stub 必须返回**非空错误**而不是 `nil, nil`。后者会让 linux 把"不支持"
当成"加载成功但零个插件"——用户把 .so 丢进 `plugins/`，引擎一声不响
用内置驱动跑起来，而协议全不对。负向验过：改成静默成功，两条测试立刻红。

### 6.3 linux 插件为什么仍然不做（结论未变，但理由更硬）

`vendor/golang.org/x/sys/` 里**只有 windows**（`go mod vendor` 按需剪的），
所以 linux 上做 dlopen 有两条路，都撞本项目自己立的目标：

- 新增 x/sys/linux 依赖 → vendor 目录与 module 数一起涨，`go mod vendor`
  换来的"无网可编"打折扣；
- 手写 syscall 桩 → 靠内联汇编写 libc 调用，可读性与"不炫技"直接冲突，
  而且这类代码一旦错就是段错误，不在压测过程里崩而在退出时崩。

于是维持 stub。**变化的不是结论，是它现在被测着**：
以前"linux 不支持"只是一句注释，现在有测试钉住它不许静默降级。
