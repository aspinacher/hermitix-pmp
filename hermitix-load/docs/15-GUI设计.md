# 脚本编辑与场景运行 GUI 设计

> 状态：v1.1（2026-11-09）　G1–G5 已全部落地
> 范围：为 YAML 声明式方言提供可视化编辑，为 `run` 提供可视化运行控制。
> **GUI 不新增任何引擎能力**——它只把 CLI 已有的能力搬到一个网页上。

---

## 1. 背景与定位

docs/14 解决了"测试工程师不想写代码"，但它只解决了**脚本格式**这一半：
脚本写得再快，`hermitix-load run xxx.yaml` 仍然是命令行、终端报表仍然是纯文本刷屏。
剩下的那一半痛点是：

- **编辑**：手写 YAML 容易漏字段、拼错 `${VAR}`，出错要等加载期报错才发现；
- **运行**：压测已经起来了，但想在结束前改时长、改 TPS、提前停，只能去编辑
  `control.yaml` 再保存（docs/03 §6.1 的控制面），而且不知道压测进行得怎么样。

本设计要补的是这两半。**核心约束：GUI 不新增任何引擎能力**——
所有操作最终仍落到现有的 CLI 语义上，GUI 只是它的一个前端。

### 与现有 CLI 的关系

| 维度 | CLI | GUI |
|---|---|---|
| 权威性 | 唯一权威 | 前移至 CLI 之上，不并行实现 |
| 能力 | 全量 | 覆盖高频操作，其余仍走 CLI |
| 部署 | 单文件二进制 | 需要浏览器 |

**一句话：GUI 是 `hermitix-load run` 的可视化外壳，不是第二个引擎。**

### 为什么选 Web 而非原生桌面

候选有三个：原生桌面（Wails / webview）、终端 TUI（bubbletea）、Web。

- **终端 TUI** 与现有终端报表职责重叠，且编辑能力受字符网格限制，
  步骤编排的 diff 可读性优势发挥不出来。
- **原生桌面** 引入 CGO 与平台构建分支，`tools/build/build.py cross` 那套
  交叉编译会变复杂（本项目明确依赖交叉编译产 linux agent）。
- **Web**：引擎本来就有 HTTP 面（controller 与 agent 通信、sink 回传），
  多一个 HTTP 服务不增加架构复杂度；前端用静态文件内嵌进二进制，
  部署形态仍是单文件。

**结论：Web，静态资源内嵌，`hermitix-load gui` 一个子命令起服务。**

## 2. 命令设计

新增一个子命令，不塞进 `run`：

```
hermitix-load gui [--addr 127.0.0.1:7788] [--open]
```

| 参数 | 默认 | 说明 |
|---|---|---|
| `--addr` | `127.0.0.1:7788` | 监听地址。默认仅回环，**不对外暴露** |
| `--open` | false | 起服务后自动打开浏览器 |

不默认 `0.0.0.0` 的理由：GUI 能启动压测，等于远程可执行任意负载生成，
 accidental exposure 的后果是打挂别人的机器。要监听外网必须显式指定。

`--open` 不默认开的理由：服务常见于远程/容器场景，那边打开浏览器没意义。

## 3. 编辑脚本的可视化

### 3.1 编辑对象

**只编辑 YAML 声明式脚本**（docs/14 的格式）。

理由：Lua / Go 方言是代码，代码用 IDE 写（CLAUDE.md 明确本项目在 IntelliJ 下开发），
给代码做表单编辑器既做不好也没有目标用户。GUI 要服务的是 docs/14 说的那群人——
会写接口用例、不想学编程语言的测试工程师。

### 3.2 三个编辑面，按用户熟练度递进

同一个文件，三种视图，可随时切换：

1. **表单视图**：默认。一个步骤一张卡片，字段逐个填。
   目标用户：完全不想碰 YAML 的人。
2. **YAML 视图**：原文编辑，带语法高亮与错误行号。
   目标用户：想微调、或表单表达不了的高级用法。
3. **预览视图**：把当前编辑内容按脚本模型序列化后的规范 YAML。
   目标用户：想确认"我填的到底生成了什么"。

**表单与 YAML 双向同步**是本设计最容易翻车的地方，处理见 §5。

表单视图按 docs/14 的 `Node` 结构组织，一个步骤一张卡片：

```
┌─ 步骤 3 / 5 ─────────────── 业务 ─┐
│ 名称  [查询订单            ]      │
│ 分组  [业务            ▾   ]      │
│ ── 请求 ─────────────────────    │
│ 方法  [GET ▾]  URL [/order?id=${}]│
│ 头    [+ 添加]  X-Token: ${token} │
│ body  [                      ]   │
│ ── 断言 ─────────────────────    │
│ ✓ 状态码200    ${STATUS} == 200  │
│ ✓ 有订单号     ${BODY} contains.. │
│ [+ 添加断言]                      │
│ ── 关联提取 ─────────────────    │
│ token  ← 左"token":"  右"        │
│ [+ 添加提取]                      │
│ 思考时间 [100] ms                │
└──────────────────────────────────┘
```

字段与 docs/14 §3.1 的脚本格式一一对应，**不引入表单独有的概念**——
否则用户学会表单后仍然读不懂 YAML，可视化就变成了另一套要学的东西。

### 3.3 校验内建

加载、保存、运行三条路径都过 `yamlscript.Parse`（`internal/yamlscript/script.go:99`）。
校验错误要能**定位到步骤序号**，而不是只给一句"空步骤"。

现有 `validate` 返回的错误已带 `steps[3]` 这样的路径前缀，
前端直接展示即可，不需要另做一套定位逻辑。

另外补一个 YAML 视图没有的检查：**未知变量提示**。
表单里填 `${XXX}` 时，若 XXX 既不在 `vars` 段、也没有任何 extract 产出，
就地标黄。这与执行器 `state.lookup` 的三级回落（run.go:113）是同一条规则，
提示口径必须一致，否则 GUI 说没问题、跑起来报未定义。

## 4. 运行场景的可视化

### 4.1 复用而非重写

运行态数据全部来自现有链路，**GUI 不自己算任何指标**：

- 场景加载：`scenario.Load` + `Validate`
- 引擎执行：`agent.New` + `LoadScript` + `Run`
- 指标：`reporter.Snapshot()` / `reporter.Total()`
- SLA 判定结果：`agent.Engine.evaluateSLA()`

GUI 只做三件事：**转发操作、推送指标、渲染**。

### 4.2 实时报表

复用 `internal/reporter` 已有的 `renderLive` 输出（ANSI 转义序列），
SSE 推给前端后再转成 HTML 表格。

这里要克制：**不要在前端重画一套报表**。终端报表的版式、
分位数算法、SLA 判定口径都是已经验证过的，前端重画必然出现口径分裂
（"GUI 的 TPS 和 CLI 的不一样"是压测工具最致命的问题）。

### 4.3 运行中控制

对应 docs/03 §6.1 已有的控制面（`control.yaml`），GUI 把它变成按钮：

| 操作 | 落到哪 |
|---|---|
| 提前停止 | `scheduler.Control` 的 Stop |
| 改结束时长 | `scheduler.Deadline.Stop()` 后重建 |
| 改流控 TPS | `throttle.Limiter` |

**运行中改参数天然有竞态**（用户正在改，引擎正在读）。
处理方式：所有控制操作走同一条串行队列，一个操作确认生效后才接受下一个。
不做乐观更新——压测数据错了没法回滚。

## 5. 关键技术决策

### 5.1 双向同步：文本为唯一真相来源 + 防抖

> 本节原写"唯一真相来源是 `Script` 结构体"，已被实现推翻，
> 理由见 §9.1。保留原方案记录是为了说明它为何不可行。

表单 ⇄ YAML 同步的规则：

- **唯一真相来源是文本本身**，不经过结构体。
- 表单改 → 对文本做手术 → 覆盖真相 → 重渲染表单。
- YAML 视图改 → 解析成结构摘要 → 重渲染表单。
- YAML 视图解析失败时保留原文本不覆盖，只在编辑器上标红错误行。
  这一条是关键：解析失败还把表单刷回去，用户打了一半的字就没了。

防抖 400ms（比原计划的 300ms 略长）：YAML 视图每次击键都全量重解析，
长脚本下会明显卡顿。

### 5.2 静态资源内嵌

`//go:embed` 把前端产物（HTML/JS/CSS）打进二进制。

理由与脚本内嵌一致（docs/02 §7 的 Go 方言就是这么做的）：部署形态保持单文件，
`tools/build/build.py cross` 交叉编译仍然一条命令产出一个能用 agent。

**前端不引 CDN**：压测环境常在内网，CDN 拉不到就意味着 GUI 白屏。
所以 Vue/React 之类要么本地 vendored，要么干脆不用框架——
本例按项目规则"简洁易懂，不炫技"，**用原生 ES module + 少量模板**，
不引入构建链。引入构建链会让 `tools/build/build.py` 之前（先 npm install）
才能编译，破坏现有工作流。

### 5.3 端口与并发

- GUI 与 `run` 同时跑只允许一次：起第二个时检测到端口占用，
  提示"GUI 已在运行"并给出地址，不要静默换个端口（用户会连错）。
- SSE 推送指标，不用轮询：1s 一推已有 reporter 的节拍可循。

### 5.4 桌面版 GUI：四条路的实测代价（2026-11-10 补记）

用户要求补一个桌面版，并表示"可以使用 CGO"。
§5.2 当初以"原生要 CGO、破坏 cross 编译"否掉了原生方案；重做评估时
先把决定性事实全部测出来，不照旧结论下判断。

#### 实测事实

| 事实 | 实测值 | 怎么测的 |
|---|---|---|
| 本机 `CGO_ENABLED` | 0 | `go env CGO_ENABLED` |
| 本机**有没有 C 编译器** | **没有** | `gcc --version` → not found；`where gcc` → 无；mingw64 / LLVM / Git 自带目录全查过，无一存在 |
| CGO 到底能不能编 | **不能** | 在临时模块里写最小 cgo 文件，`CGO_ENABLED=1 go build` → `cgo: C compiler "gcc" not found` |
| 现有依赖里的 CGO 包数 | 0 | `go list -f '{{.CgoFiles}}' ./...` 全为 `[]` |
| 纯 Go 能否调 Win32 | **能** | 加 `golang.org/x/sys` 后 `LoadLibrary("user32.dll")` + `GetProcAddress(CreateWindowExW)` 在 `CGO_ENABLED=0` 下全部成功 |
| 交叉编译（GOOS=linux） | 当前通过，加 `x/sys` 后**仍通过** | `python tools/build/build.py cross` |
| 本机 WebView2 运行库 | 有（156 / 157 两个版本） | `Program Files (x86)\Microsoft\EdgeWebView\Application` |
| `WebView2Loader.dll` | **本机没有**（全盘搜索 EdgeWebView 目录无果） | 它是**再分发文件**，要自己随程序交付，不是运行库自带的 |
| 浏览器 | Edge 与 Chrome 都在 | — |
| 装 C 工具链的可能 | 可（`winget` 与 `choco` 都可用） | — |

#### 两个被实测改写的结论

**结论一：原生窗口不需要 CGO。**
§5.2 写的"原生桌面引入 CGO"对 Wails/webview 这类 cgo 绑定成立，
但**不成立**于"原生窗口"本身：`x/sys/windows` 是纯 Go 的 Win32 入口，
注册窗口类、建窗口、跑消息循环都不需要 C 编译器。这一点直接推翻了
"要原生就必须装 gcc"的推断。

**结论二：CGO 在这台机器上现在就用不了**
（没有 gcc，而用户说"可以使用 CGO"）。要走 CGO 路线，
前置动作是 `winget install mingw-w64` 之类装一套 C 工具链，
并让 `tools/build/build.py` 显式设 `CGO_ENABLED=1`。那是可做的，
但它是**一项新的环境前提**，不是零成本开关。

#### 三条路的代价（按实测重画）

| 方案 | 新依赖 | CGO | cross 编译 | 用户体验 | 现状 |
|---|---|---|---|---|---|
| **A. 双击即开的启动器** | 0 | 无 | 不受影响 | 快捷方式点开即用；无托盘、无原生窗口 | **已可用**（`--open` 刚修好） |
| **B. 纯 Go 原生窗口 + 内嵌 Edge** | `x/sys`（已可加） + `WebView2Loader.dll` 随包 | 无 | 不受影响 | 真原生窗口，无浏览器地址栏 | 可行，工作量最大 |
| **C. 纯 Go 原生窗口 + 托盘** | `x/sys` | 无 | 不受影响 | 原生窗口 + 最小化到托盘 | 可行，托盘图标要引 `.ico` 资源 |
| **D. Wails / cgo-webview** | 大 | **有** | 需按 GOOS 分支 + 装 gcc | 真原生窗口 | 需先装 C 工具链 |

**A 的限制**（上一版我说错过，已更正）：Go 标准库没有创建系统托盘图标的
API，Windows 上那要调 Win32 的 `Shell_NotifyIcon`。所以"零依赖的托盘"
不存在——但注意 B/C 都有 `x/sys`，托盘在纯 Go 下是能做的，
只是要自己备一个 `.ico` 并处理托盘菜单的消息循环。

#### WebView2 这条路的关键风险

B 看起来最理想（原生窗口 + 不加 CGO），但它有三个真实的坎：

1. **`WebView2Loader.dll` 必须随程序交付**。它不是运行库的一部分，
   本机全盘搜索无果就是证据。交付物从"一个 exe"变成"exe + dll"
   （或把 dll 用 `go:embed` 内嵌再运行时落盘）。
2. **COM 调用的样板代码量可观**。`CreateCoreWebView2Environment` 一族
   要自己声明 vtable 或用支持库；纯 Go 手写 COM 可读性差，
   与项目规则"代码尽可能简洁易懂，不要炫技式抽象"直接冲突。
3. **长时间没人维护的风险**。这类纯 Go COM 绑定多是小库，
   而 Wails 虽然重、背后有活跃维护。

**若接受"exe + dll"两文件交付**，B 是唯一同时满足
「原生窗口 + 不加 CGO + 不碰 cross」的路。

#### "不用 WebView2 行不行"——先把要付多少代码量出来

用户问 WebView2 是不是太重。回答这个之前先量家底，
因为**"不用它"的代价不是零**：

| 项 | 现状 |
|---|---|
| `guiserve` 生产代码 | **1338 行** |
| 前端四个页面 | 39KB，其中 **JS 636 行**（业务逻辑 444 + DOM/网络 158） |
| Go 侧 HTTP 端点 | 13 个 + 1 个 SSE |
| `guiserve` 测试 | 37 个 |

**关键事实：那 1338 行 Go 代码没有一行依赖浏览器**
（场景发现/校验、脚本读写与手术式编辑、表单结构、run 生命周期、
SSE 推送、运行中控制）。丢掉的是 636 行前端，要重写的是显示层。
SSE 消费端只要 12 行，`render()` 是纯函数式的 DOM 更新。

于是两条"不用 WebView2"的路，代价分别是：

**路 B1：原生窗口 + 内嵌 IE/边缘内核。**
Windows 自带 `WebBrowser` 控件（COM，`shdocvw`/`Shell.Explorer`）
**不需要 WebView2Loader.dll**——那是这条路相对 B 的优势。
但它渲染的是 IE 内核：现有前端的 ES module、`fetch`、
`EventSource`、CSS 变量**大概率不能用**，等于 636 行前端要按 IE8 的
水平重写。省一个 dll，赔上全部现代 JS。
**不推荐。**

**路 B2：原生窗口 + 自绘控件。**
`x/sys/windows` 建窗口后，用按钮/列表/文本框等 Win32 标准控件拼界面。
原生窗口的最小骨架约 40 行（已实测估过）。
但真要能用的界面远不止这个数：表格要自己画或用 `SysListView32`、
表单布局要手工算坐标、实时报表的曲线要 GDI 自绘。
**四个页面的等价实现量级在 1500–2500 行**，且
布局用绝对坐标意味着"改个字号就错位"——而现有前端是 CSS 流式布局。

#### 结论：在"已经有 636 行前端"这个前提下，WebView2 反而轻

| 方案 | 新代码量 | 交付物 | 代价 |
|---|---|---|---|
| **A 启动器** | ~0 | 一个 exe | 无托盘、无原生窗口 |
| **B WebView2 原生壳** | **~150–250 行**（壳 + COM 装载） | exe + 1 个 dll（或内嵌后仍单文件） | dll 随包；COM 样板 |
| **B1 IE 内核** | 636 行前端大改 | 一个 exe | 丢出现代 JS 特性 |
| **B2 自绘 Win32 控件** | **1500–2500 行** | 一个 exe | 绝对坐标布局、无 CSS |

**所以"过于重量级"这个担心要换个角度看**：WebView2 的重量是
**运行时**重量（Edge 内核，运行时已有、不用我们分发代码），
而不是**代码**重量。按"我们要写多少代码"算，
它是四条里最轻的；按"用户机器上要有什么"算，本机已装 156/157 两个版本。

**真正值得担心的是另外两件事**，我已经写进上面的风险节：
`WebView2Loader.dll` 要随包交付；纯 Go 手写 COM 与"不炫技"的项目规则
有张力。第二点可以缓解：COM 装载集中在**一个文件、约 150 行**，
其余代码完全不碰 COM。

**我的建议**：先做 A（已可用，五分钟），同时按 B 做一个最小壳验证
（建窗口 + 载入 `http://127.0.0.1:7788` + 关窗时停服务）。
壳验证通过再决定要不要投入完整迁移。**不要一开始就 B2**——
自绘控件的成本在这个项目里收不回来。

#### GTK（GTK3 时代）：为什么它一直没进候选

用户提 GTK。以下是**装依赖之前**的记录，保留是为了说明它是怎么被排除的；
装完之后的重判见下一节「GTK4」。

| GTK 的依赖 | 本机实测 |
|---|---|
| GTK 运行时 | **不在**。`Program Files\GTK3-Runtime Win64`、`C:\gtk\bin`、msys64 全无，`libgtk-3-0.dll` 也不在 PATH |
| `pkg-config` | **原先不在**（gotk3 编译时要用它定位 GTK 的头文件与库） |
| C 编译器 | **原先不在**（gotk3 是 cgo 绑定，实测 `gcc not found`） |

`github.com/gotk3/gotk3` 的源码拉得下来，但拉得下来不等于编得动——
上面三样缺一样都到不了编译。

**但比"本机装不了"更要命的是：它打偏了。**
本项目的 `tools/build/build.py cross` 产的是 **linux/amd64 的 agent**
（压测执行机，无界面需求）。而 GTK 绑定的价值恰在 Linux 桌面——
也就是说，即便装了 GTK，它服务的是"Linux 上的桌面 GUI"，
而这个项目**不需要 Linux 桌面**：GUI 只在开发/操作台（Windows）上用，
压测机只需要无界面、单文件、静态链接的 agent。

**用 GTK 反而会把一件现在很干净的事弄脏**：现在 linux agent 是
`CGO_ENABLED=0` 的纯静态产物（刚实测通过），不依赖目标机任何动态库。
引入 GTK 后它要么变成"glibc 版本敏感的动态二进制"，
要么得为它单独留一条非 GTK 的构建路径。

**所以 GTK 在这个项目里的定位是错配的**：它的优势（跨 Linux 桌面）
不是我们的需求，它的代价（CGO + 运行时依赖 + 动态链接）
全落在我们唯一在意的交付物（linux agent）上。

真要做 Linux 桌面 GUI，单独走 Wails/GTK 的一条支线另说——
那需要先把 linux agent 的构建与 GUI 的构建彻底分开，
而这是构建体系的改动，不属于"给现有 GUI 加个桌面外壳"。

#### GTK4：已按最新稳定版装齐并验证通过（2026-11-10）

用户要求按 GTK4 最新稳定版装。原先的结论是"本机装不了所以不成立"，
那个结论**建立在一个可以改变的前提上**（缺 gcc / GTK / pkg-config），
所以先把前提补上再判断，而不是拿环境缺失当技术结论。

**装的什么**

| 组件 | 包 | 版本 |
|---|---|---|
| C 工具链 | `BrechtSanders.WinLibs.POSIX.UCRT` | gcc 16.2.0-r3（MinGW-W64 UCRT） |
| GTK4 运行时 | `wingtk.gvsbuild.GTK4`（wingtk/gvsbuild） | **GTK 4.24.1**，含 Cairo / GStreamer / pkg-config |

两者都是 `winget --source winget` 的 portable 包，落在
`%LOCALAPPDATA%\Microsoft\WinGet\Packages\` 下（非交互安装：
`--accept-package-agreements --accept-source-agreements --disable-interactivity`）。

复现命令（**不要用 `--source msstore`**，它会卡在交互式协议确认上，
`--disable-interactivity` 下直接报错退出）：

```bat
winget install --id BrechtSanders.WinLibs.POSIX.UCRT --source winget ^
  --accept-package-agreements --accept-source-agreements --disable-interactivity
winget install --id wingtk.gvsbuild.GTK4 --source winget ^
  --accept-package-agreements --accept-source-agreements --disable-interactivity
```

装完**不会自动进 PATH**，`go build` 要用 cgo 时得显式给环境变量
（路径含固定的 machine-specific 目录名，故用变量而不是写死）：

```bat
set PATH=%LOCALAPPDATA%\Microsoft\WinGet\Packages\BrechtSanders.WinLibs.POSIX.UCRT_*\mingw64\bin;%PATH%
set PATH=%LOCALAPPDATA%\Microsoft\WinGet\Packages\wingtk.gvsbuild.GTK4_*\bin;%PATH%
set PKG_CONFIG_PATH=%LOCALAPPDATA%\Microsoft\WinGet\Packages\wingtk.gvsbuild.GTK4_*\lib\pkgconfig
set CGO_ENABLED=1
```

**两个自己踩过的坑**：

- winget 装的是 **portable 包**，`WinGet\Links` 下**没有**可执行别名，
  新开的 shell 里 `where gcc` 找不到。别据此判断"没装上"。
- gvsbuild 的 DLL **不带 `lib` 前缀**：是 `gtk-4-1.dll` 而不是
  `libgtk-4-1.dll`（glib 同理是 `glib-2.0-0.dll`）。照 Autotools 的
  命名去找会以为没装。
- WinLibs 的 gcc 在包内 `mingw64\bin\` 下，比顶层深一层，
  浅层遍历（`os.walk` 限深度）会漏看。

**验证结果**

| 验什么 | 结果 |
|---|---|
| `pkg-config --modversion gtk4` | **4.24.1** |
| `gcc --version` | gcc 16.2.0-r3，`x86_64-w64-mingw32` |
| `gotk4/pkg/gtk/v4@v0.4.1` 最小窗口 `go build` | **成功**，产物 29MB exe |
| `LoadLibrary("gtk-4-1.dll")` | **成功**（错误码 0，依赖链完整） |

编译期只有 warning：`conflicting types for built-in function 'free'`。
那是 gotk4 的 cgo 包装与 MinGW 头文件的老冲突，**不影响产物**。

**绑定选型**：`github.com/diamondburned/gotk4`，最新稳定 **v0.4.1**
（`gotk3` 家族不做 GTK4；`eywalkers/gtk4-go`、`gotk3/gotk4` 这两个名字
都不存在，别照 GTK3 的经验找）。

**一个我自己读错又改过来的地方，记下来免得重犯**：
我先前在 `gotk4` 全部源码里数 `import "C"`，得到"54 个文件里只有 1 个"，
差点据此判断"运行时不碰 cgo，所以本机缺 gcc 也无妨"。**数错了对象**——
运行库在**另一个 module**：`gotk4/pkg`。单独把它拉下来数，
**89 个文件里 68 个用 cgo**（atk / cairo / glib / gtk / gdk 全在列）。
所以"装 gcc"这一步不是可选的，正是我一度想省掉的那一步。

#### 但装得上不等于应该用：错配依然在

前提补齐后可以做完整判断了。技术障碍已除，剩下的是**设计错配**：

1. **交付物形态变化**。现在 GUI 是 `CGO_ENABLED=0` 的纯静态单文件
   （linux agent 已实测确认）；走 GTK 后它变成
   **glibc 版本敏感的动态二进制 + 依赖 GTK 运行时**。
2. **用户侧多一个前提**。操作机上要装 GTK4 运行时——而现在的
   GUI 是"一个 exe 拷过去就能跑"。
3. **cross 那条路要分开**。`tools/build/build.py cross` 产 linux agent，
   它不需要 GTK；GUI 若要 GTK，得留一条独立的构建路径，
   并在文档里说清"哪条命令产什么"。

**判断**：GTK4 现在是**可行**的（已验证），但代价是交付物从
"零依赖单文件"变成"需装运行时 + 动态链接"。
它与 WebView2 方案的差别在于：WebView2 的运行时在 Windows 上
**大概率已装**（本机就有 156/157 两个版本），而 GTK4 运行时
**一定没装**（本机原先就没有）。

**下一步（未做）**：真要落地，先做最小壳验证——用 gotk4 建一个窗口、
内嵌一个 `Gtk.ScrolledWindow` + `WebView2`-less 的占位控件，
确认"建窗 → 关窗停服务"这条闭环；再谈迁移 1338 行 Go + 636 行前端。

#### 最终结论（2026-11-10，加入"绿色版/无网"约束后重判）

用户随后补了三条要求：**跨平台且布局一致**、**绿色版/无网一键安装**、
**插件与脚本可开发且不加 C 工具链**。把它们套上来，结论从
"GTK 可行"变成"**都不做原生窗口**"。

| 约束 | 对原生窗口的含义 |
|---|---|
| 绿色版 / 无网一键安装 | WebView2 方案要随包交付 `WebView2Loader.dll`（本机实测没有，
且它是再分发文件）；GTK 方案要用户装 GTK4 运行时。**两条都破坏"一个 exe 拷过去就能跑"** |
| 跨平台布局一致 | 现有前端 1236 行 / JS 691 行，用了 ES modules、EventSource、
fetch、CSS 变量、grid。**内嵌 IE/Trident 控件会把整个前端作废**；
换 toolkit 重画则"一致"退化成"两套各自实现" |
| 不加 C 工具链 | 纯 Go 绑 WebView2 要 `purego`（alpha、66 依赖）；
绑 GTK 要 cgo。**两条都碰这条** |
| 代码简洁 | COM vtable 样板 / GTK 信号量与 docs/15 §5.2 的"不炫技"直接冲突 |

**反过来说清现有形态已经满足到什么程度**（实测）：

- `bin/hermitix.exe` **单文件 20MB、`CGO_ENABLED=0`**
- 依赖 **8 个 module 已 `go mod vendor`**，无网可编（实测：空 `GOMODCACHE`
  + `GOPROXY=off` 下 `go build` 成功）
- GUI 是 `hermitix-load gui` 一个子命令，浏览器即界面

**所以桌面版 GUI 的设计是：不做嵌入浏览器的原生窗口，改为
"零依赖的原生外壳 + 复用现有 Web UI"**——外壳只做三件事：一个窗口
（或托盘）承载"打开界面 / 显示运行状态 / 退出",界面本身仍然是那个
已经工作、已经跨平台的 Web UI。

这条路同时满足全部四条约束：不加依赖（`x/sys` 已在依赖树）、
不加 CGO、绿色版不变（仍是单文件）、布局天然一致（同一份 HTML）。

**仍未决的一点**（需要产品决策，不是技术）：外壳的形态取
"单窗口（内置浏览器控件，但要付 COM/dll 代价）"还是
"托盘 + 点开系统浏览器（零代价，但窗口是浏览器的）"。
技术评估倾向前者的替代方案——即**托盘 + 系统浏览器**，
理由是前者的两条代价（dll 分发、COM 样板）与"绿色版"直接矛盾。

#### 5.5 落地：GTK4 完全原生桌面应用（2026-11-11 起）

**本节推翻 §5.4 的最终结论，也推翻上面那句"仍未决"**：用户明确要
"真正的桌面应用"、点名 **GTK4 框架**、并且**不要任何浏览器**——
不内嵌浏览器控件，也不弹系统浏览器。§5.2 的"Web 优于原生"、
§5.4 的"托盘 + 系统浏览器"，产品层面均已被取代。
§5.4 记录的 GTK4 环境验证（gcc 16.2.0 + GTK 4.24.1 + gotk4 v0.4.1
编译通过）正好是这一步的地基，全部复用。

**形态**：完全原生的 GTK4 应用（gotk4 绑定）——场景列表、场景摘要、
脚本编辑、运行控制、实时曲线、SLA 结果全部是原生控件，
界面参照 **LoadRunner Controller 的三页式（设计/运行/结果）** 组织；
数据一律走 guiserve 的 HTTP API，与 Web/CLI 同一条命令执行链，
**不内嵌也不弹任何浏览器**。详细布局与任务拆分见
`docs/20-原生桌面应用设计.md`。服务仍在本进程内（guiserve 复用），
**关窗即停服务**。

```bash
python tools/build/build.py gtk          # 产出 bin/hermitix-load-gtk.exe
bin/hermitix-load-gtk.exe gui --native
```

**三个实现决定**：

1. **显式 `gtk` 构建标签，不用 `cgo` 标签。** 本机 CGO_ENABLED 默认为 1，
   挂 `cgo` 标签会让什么都不配的 `go vet ./...` 也去编 gotk4，
   没设 GTK 环境就全仓红。显式标签把 GTK 编译圈死在
   `build.py gtk` 唯一一条路径里；标签后的代码会烂的风险
   由 `build.py gtk` 每次跑 `go vet -tags gtk` 兜住。
2. **交付物分双轨**。`hermitix.exe` 仍是 CGO_ENABLED=0 纯静态
   （绿色版、无网可编、linux agent 同源——§5.4 的三条资产保住了两条）；
   `hermitix-load-gtk.exe` 是 CGO 构建，需要 GTK4 运行时。
   非 GTK 构建上 `gui --native` **在 bind 端口之前**明确报错并给出
   构建指引（`desktop.Supported()`，镜像 `tray.Supported()` 纪律），
   不静默降级。
3. **主循环用 glib.MainLoop 而不是找 gtk.Main**。GTK4 已删掉 gtk_main；
   gotk4 v4 里主循环是 `glib.NewMainLoop(glib.MainContextDefault(), false)`。
   `desktop.Quit()` 跨线程退循环是安全的（g_main_loop_quit 线程安全），
   服务死掉时从 Serve goroutine 投递退出——GTK 控件则绝不跨线程碰。

**vendor 的一次性行尾重写**：本机 `core.autocrlf=true`，
`go mod vendor` 重写 vendor 时把既有模块统一成 LF，git 显示全量 M。
语义差异为零（`git diff --ignore-cr-at-eol` 下仅 modules.txt +24 行）。
新增 `.gitattributes` 把 `vendor/** -text`，此后 go mod vendor
不再产生 300 文件的假差异。

**代价如实记下**：vendor +11.5MB（gotk4 源码，`go mod vendor` 只拷
import 到的包）；GTK 构建产物运行时要求 PATH 上有 GTK4 的 bin
（DLL 搜索）。绿色版已解决：`tools/lib/gtkruntime` 按导入闭包收集最小 DLL 集（30 个/32.6MB）到 bin/gtk-runtime，`build.cmd gtk` 自动随构建产出；实测 PATH 无 GTK 时 exe 正常起窗。原"未决"的
清单问题就此关闭。

**验证**（2026-11-11 真机）：

| 验什么 | 结果 |
|---|---|
| 默认构建 `build.py`（无 GTK 环境） | 全绿，主线未受影响 |
| `build.py gtk`（vet -tags gtk + 编译） | 通过（仅既有 free warning） |
| gtk exe `gui --native` 起窗 | 服务 bind 7788，`/api/run/list` 200 |
| WM_CLOSE 优雅关窗 | 进程退出，**7788 立即释放**（闭环达成） |
| 默认 exe `gui --native` | bind 之前明确报错 + 构建指引，端口未占 |
| 单测（guiOptions 四返回值、互斥、桩契约） | 全绿 |


#### 落地：`hermitix-load gui --tray`（2026-11-10 实施）

产品决策就按上面的技术评估走：**托盘 + 系统浏览器**。
`internal/tray/`，零新依赖，`tools/build/build.py cross` 仍然一条命令。

```bash
hermitix-load gui --tray [--addr 127.0.0.1:7791] [--open]
```

托盘只做壳：左键打开界面、右键出菜单（打开界面 / 退出）。
`--open` 与 `--tray` 是两个独立开关，同给也各生效各的；
`--tray` 下默认自动开浏览器（否则用户只看到一个图标，
不知道要右键——那是"有了却找不到"）。非 Windows 平台明确报错
"托盘仅 Windows 支持"，**不静默降级**成普通模式。

**三个实现上的决定，都是踩过坑才这么写的**：

1. **服务必须跑在 goroutine，主线程留给消息循环。**
   Win32 要求窗口过程跑在创建窗口的那个线程上。反过来让
   `srv.Serve()` 占着主线程，托盘永远收不到消息——
   症状是"图标有、点了没反应"，而代码看哪都对。
2. **先 bind 再亮托盘。** bind 放进 goroutine 的话，
   端口冲突要过一会儿才从日志冒出来，而托盘图标已经亮着——
   用户看到"托盘好好的但网页打不开"。`Server.Listen()` 就是为此拆出来的。
3. **退出必须先停服务。** 只退出消息循环而监听还在，
   下次 `gui` 报端口占用，而托盘里已经没有 hermitix-load 了——
   这是用户最难联想到的一类残留。

**一个差点漏掉的事实**：仓库 `go mod vendor` 之后，
`vendor/golang.org/x/sys/windows` 是 `go mod vendor` **按需剪出来的子集**
——里面只有 `EnumWindows`/`ShellExecute` 一类，
`RegisterClassEx`/`CreateWindowEx`/`GetMessage`/`Shell_NotifyIconW`
**全都没有**。原先判断"`x/sys` 已在依赖树里所以托盘零成本"，
那是看着**模块缓存**得出的结论，不是看着 vendor 得出的。
 NewLazyDLL / NewProc / NewCallback 三个原语还在，所以自己声明
那十几个入口即可，仍然不引新 module（`vendor/modules.txt` 实测未变）。

**代价如实记下**：`NOTIFYICONDATAW` 这类结构体要自己声明，
这是 Win32 的固定 ABI，字段顺序错一位就是**静默**内存错。
所以 `internal/tray/tray_test.go` 逐字段钉住偏移（含 cbSize 后那 4 字节
对齐填充）与 16 个入口函数的可解析性——这类错编译期查不出来，
只能事先钉死。


## 6. 目录归属

按 CLAUDE.md 规则 6（不随意新增文件，先规划目录）：

| 内容 | 位置 |
|---|---|
| 后端 HTTP 服务 + 路由 | `internal/guiserve/` |
| 前端静态资源 | `internal/guiserve/web/` |
| CLI 子命令 | `cmd/hermitix-load/commands.go` 加 `cmdGui` |
| 本文 | `docs/15-GUI设计.md` |

不放在 `pkg/`：这不是给脚本作者用的公开 SDK。

## 7. 分期

> 落地状态：G1–G5 全部完成（2026-11-09，commit d90a5f0）。
> CLI 侧的 J1–J4 亦已完成，故"先 CLI 后 GUI"的次序已走完。

| 阶段 | 内容 | 状态 |
|---|---|---|
| G1 | `hermitix-load gui` 起服务，能加载场景列表 | ✅ |
| G2 | YAML 脚本编辑（YAML 视图 + 校验 + 保存） | ✅ |
| G3 | 表单视图 + 双向同步 | ✅ |
| G4 | 运行场景 + 实时报表推送 | ✅ |
| G5 | 运行中控制 | ✅ 停止 + 改时长 + 改 TPS |
| G6 | 桌面外壳：`--tray` | ✅ 托盘 + 系统浏览器，零新依赖（§5.4） |
| G7 | 原生桌面应用：`--native` | 🚧 完全原生 GTK4，无浏览器；窗口/服务闭环已落地，三页式界面见 docs/20（§5.5） |

### 7.1 TPS 运行中调整：当初的判断错在哪

原计划 G5 含"改流控 TPS"，当时的结论是"`throttle.Limiter` 的速率构造时
定死，没有运行中调整的入口，要做得先给令牌桶加 `SetTPS`"，因此判定为
越界、单独立项。

**这个判断只对了一半。** `Fixed.Adjust(tps)` 与 `Fixed.Current()` 早就存在，
且有单测（`TestFixedAdjustAffectsRate`）。缺的不是 throttle 的能力，
是让它**可及**：方法不在 `Limiter` 接口上，而 `throttle.New` 返回接口，
生产代码根本拿不到具体类型。

后来做的时候（2026-11-09，commit 5d5c7dc 起）按这条路径补完：
把 `AdjustTPS`/`CurrentTPS` 提上接口 → scheduler 加 `setTPS` 指令 →
Engine 薄转发 → GUI/CLI 两条 applier 传入 limiter。

**值得记下的两点教训**：

1. **"现有能力够不够"和"现有能力是否可及"是两件事。** 前者看的是包里有
   没有这个方法，后者看的是调用方拿到的类型上有没有它。审计只看前者，
   结论就是"已经有了、只差界面"，而界面做好了接上去才发现根本接不了。

2. **当初立的"不借 GUI 之名扩引擎"这条界是对的，但结论下错了。**
   给令牌桶加一个运行中调参的入口不算扩引擎——它不改变执行模型，
   只是让已有的令牌桶参数可变。真正越界的是"运行中改并发用户数"
   （users 决定虚拟用户 goroutine 数，那是增减执行主体），那条至今没做。


## 8. 不做

- 代码方言（Lua / Go）的可视化编辑
- 多人协作编辑（没有实时协同需求，引入 OT/CRDT 是过度设计）
- 前端框架与构建链（见 §5.2）
- 认证鉴权（默认仅回环；要对外监听时由运维在前面加反向代理）
- **内嵌浏览器的原生窗口**（GTK4 / WebView2 / Wails / cgo-webview）。
  理由见 §5.4 的最终结论：全部四条约束（绿色版、无 CGO、跨平台布局一致、
  代码简洁）都指向"原生外壳 + 复用现有 Web UI"，而不是嵌入浏览器。
  这条是**已论证后主动放弃**，不是没做。

## 9. 实现过程中推翻的两处设计

文档会错，实现逼出的结论更可靠。记在这里免得后人照着原方案重做一遍。

### 9.1 双向同步的真相来源是文本，不是 Script 结构体

§5.1 原写"唯一真相来源是内存中的 `Script` 结构体"。实际实现时与 G2 确立的
"保存写用户敲的字、不重新序列化"直接冲突——结构体中转会把注释全丢掉，
而脚本注释里写着"这个 token 边界依赖服务端返回格式"这类引擎不建模的信息。

改用 `yaml.Node` 手术（`internal/guiserve/scriptedit.go`）：真相来源是文本，
表单与 YAML 两个视图都从同一份文本出发，不会出现"两边理解不同"。

### 9.2 缩进不能用字符串换算归一

曾打算把 `yaml.Marshal` 的 4 空格事后减半成 2 空格。实测会把合法文件改成
解析失败——序列项的映射缩进与普通映射不同，机械减半破坏层级关系。

改用 `Encoder.SetIndent(2)` 交给编码器。相应的测试不变式也从
"缩进必须正好 2 空格"改成"幂等且可再解析"：缩进是风格问题，
解析不了是正确性问题。
