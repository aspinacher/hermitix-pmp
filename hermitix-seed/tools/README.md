# hermitix-seed 辅助脚本（Go）

> 本项目规定「不直连 bash / PowerShell / cmd」（见全局规则与项目 CLAUDE.md）。
> 这些脚本把常用的构建、启动、环境探测封成单一命令，避免手敲 shell。
>
> **2026-11-10 由 Python 重写为 Go**。原因：编译出无依赖的单文件可执行程序，
> 团队里没装 Python 的同学也能直接跑；且 Windows 下不会因 codepage 把中文日志
> 打成乱码。原 Python 版（`*.py`）已删除，Git 历史里可查。
>
> **四个命令与 Python 版行为逐项对过账**（退出码、关键输出、产物 sha256 均一致）。

## 命令一览

| 命令 | 用途 | 替代的原 Python 脚本 |
|---|---|---|
| `hx` | **一把梭入口**：`hx run x.groovy` ≙ `hx-run cli run x.groovy`（自动补 cli）；`hx demo` 一键建演示工作区并造数+核验 | （新增，2026-11-11） |
| `hx-edit` | **规格驱动的结构化编辑器**：JSON 规格执行 replace/append/verify（CRLF 感知、expect 次数校验、不命中不改动）；非 ASCII 用 \uXXXX，彻底绕开命令行编码损耗 | （新增，2026-11-12） |
| `hx-file` | 读/找/替换/追加/复制/删除的单一命令入口（hx-edit 的前身，保留） | （新增） |
| `hx-mvn` | Maven 包装：定位 JDK 25、注入 UTF-8、透传退出码 | `mvn.py` |
| `hx-run` | 启动 hermitix-seed：cli / gui / serve，jar 与 classpath 两种模式 | `run_app.py` |
| `hx-probe` | 探测本地构建环境：JDK / Maven / 仓库连通性 | `probe_env.py` |
| `hx-deps` | 查询中央仓库里关键依赖的近期版本 | `check_deps.py` |
| `hx-stamp` | 比对源码与 `target/*.jar` 的新旧，过期即退出码 1 | （新增，替代「凭记忆判断」） |
| `hx-smoke` | **全 CLI 冒烟**：一条命令跑完所有顶级命令（含 serve 起停探测）；jar 陈旧先打包，拒绝验旧代码 | （新增，2026-11-13，取代 bash 冒烟节） |

## 用法

```bash
# 先构建一次（之后 tools/bin 下就有可执行文件）
cd tools && go build -o bin/hx.exe ./cmd/hx
cd tools && go build -o bin/hx-mvn.exe ./cmd/hx-mvn
cd tools && go build -o bin/hx-run.exe  ./cmd/hx-run
cd tools && go build -o bin/hx-probe.exe ./cmd/hx-probe
cd tools && go build -o bin/hx-deps.exe  ./cmd/hx-deps
cd tools && go build -o bin/hx-edit.exe ./cmd/hx-edit
cd tools && go build -o bin/hx-file.exe ./cmd/hx-file
cd tools && go build -o bin/hx-stamp.exe ./cmd/hx-stamp
cd tools && go build -o bin/hx-smoke.exe ./cmd/hx-smoke

# 仓库根目录下的常用调用
tools/bin/hx.exe demo                               # 一键跑通：建演示工作区→造数→核验（新用户先跑这条）
tools/bin/hx.exe run scripts/客户造数.groovy -w .   # ≙ hx-run cli run ...
tools/bin/hx-mvn.exe -o test                       # 跑全量测试
tools/bin/hx-probe.exe                             # 先确认这台机器能不能编译
tools/bin/hx-deps.exe                              # 看看有没有可升级的依赖
tools/bin/hx-stamp.exe                             # 改完代码先跑它：确认验的不是旧 jar

tools/bin/hx-run.exe --classpath cli run scripts/客户.groovy -w .
tools/bin/hx-run.exe --classpath cli plugin list -w target/demo/ws
tools/bin/hx-run.exe serve -w . -p 8080            # 起 Web 服务
tools/bin/hx-run.exe gui .                         # 起桌面窗口

tools/bin/hx-run.exe cli run x.groovy --dry-run    # 只打印将要执行的命令
```

> 仓库根目录放了 `hx.cmd`（转发到 `tools/bin/hx.exe`）：cmd 里直接敲 `hx`，
> PowerShell 里用 `.\hx`（PATH 上的 Mercurial 同名，显式路径不会被遮蔽）。

`hx-run` 的三个开关：

- `--build` —— 强制重新构建（默认 jar 不存在时才构建）
- `--classpath` —— 用 `target/classes` + 依赖 classpath，而不是打好的 jar。
  跑测试夹具或在 IDE 外调试时用。
- `--dry-run` —— 只准备并打印命令，不真正启动。

## hx-edit 规格（改文件的第一选择）

Windows + GBK 控制台下，任何含中文/引号/多行的改动都**不要拼 shell 命令**——
用支持 UTF-8 的编辑器写规格文件，再执行（本会话三次文件污染事故的终点方案）：

```json
[
  {"op": "replace", "file": "src/.../X.java",
   "find": "锚点文本（须唯一）", "replace": "新文本", "expect": 1},
  {"op": "append",  "file": "docs/...md", "text": "追加内容"},
  {"op": "verify",  "file": "docs/...md", "contains": "落地字样"}
]
```

- `replace`：`find` 必须命中；给了 `expect` 则命中次数必须相等，否则**该文件不改动**
- `append`：追加到文末；`text` 里的 `\n` 会按目标文件行尾风格（CRLF/LF）对齐
- `verify`：文件必须包含 `contains`，否则失败
- 非 ASCII 一律 `\uXXXX`（GBK 控制台会搅乱直接写的中文；规格文件自身存 UTF-8）
- 任一操作失败即停止、退出码 2（已完成的操作不回滚——每个操作自带验证）
- 规格文件放 `tools/specs/`（随用随写、可复用、可审查）

```bash
tools/bin/hx-edit.exe apply tools/specs/xxx.json
```

## 冒烟：一次跑完所有 CLI 命令

```bash
tools/bin/hx-smoke.exe            # 跑全部顶级命令 + serve 起停探测（-v 透传子进程输出）
```

一条命令验完整套 CLI：demo → run → preview → check → verify → replay →
infer → diff → param get/set → plugin list → node list → serve。
任一失败退出码 1；`-v` 可看到具体哪一步的输出。

两道内建防呆：

- **jar 陈旧先打包**——先跑 `hx-stamp`，过期就重新 package；冒烟拒绝验旧代码（坑 9）
- **步骤惰性求值**——verify/replay 的批次目录、infer/diff 的样例文件都是前几步的
  真实产物（构造步骤表时它们还不存在，所以用闭包延迟取）

实测输出形如 `[通过] run (退出码 0)` … `冒烟结果：通过 13，失败 0`。
2026-11-13 首跑即抓到两处真实问题：`param get` 多传了参数名（语法是
「脚本 实体 字段」）、`diff` 的形态比对只对**定长**输出实现——随后 demo 脚本
补了定长输出（展示多输出端：CSV + XML + 定长）。

## 为什么有这些脚本

不是「为了用 Go 而用 Go」，每条都对应一个真实的环境坑：

1. **`hx-mvn` / `hx-run` 必须定位 JDK 25**：本机 `JAVA_HOME` 指向 GraalVM 17，
   直接 `mvn`/`java` 会因 `release=25` 编译失败；而 `java`/`mvn` 都不在 PATH。
2. **必须注入 UTF-8**：Windows 控制台默认 GBK，项目规定日志中文，
   不设 `-Dfile.encoding=UTF-8` 则满屏乱码，容易误判成工具坏了。
3. **GUI 需要放开原生访问**：JDK 25 对 JavaFX 要求 `--enable-native-access=ALL-UNNAMED`。
4. **退出码必须透传**：脚本与 CI 靠它判断成败。所有命令都透传子进程退出码，找不到 JDK/Maven 时返回 2 并说清缺什么，不悄悄退 0。
5. **`hx-edit` / `hx-file` 绕开命令行编码损耗**：Windows + GBK 控制台下拼 shell 命令传中文/引号必坏（本会话三次文件污染事故）——规格文件 + 结构化入口才是可靠路径，见「hx-edit 规格」一节。
6. **`hx-smoke` 把「能跑」变成一条命令**：冒烟脚本曾是 bash/Python 遗产，本身就在腐烂；Go 化后随命令增删同步维护，且拒绝验旧 jar。

## 测试

```bash
cd tools && go test ./...
```

覆盖的是「最容易被改错、又最难靠肉眼发现」的部分：JDK/Maven 的定位规则、
JVM 参数的完整性（UTF-8 三件套 + GUI 原生访问）、超长参数的折叠、
三个开关的剥离。环境相关的断言一律用 `t.Setenv` + 临时目录构造，
**不依赖本机真的装了某个 JDK**——否则在别人机器上会假失败。

## 修改这些脚本前（一条被违反过三次的教训）

**不要用脚本的「查找替换」来改 Go 源码。** 用编辑工具（或手动）改。

原因：Python/Node 写脚本做字符串替换时，`\n` 会被吃成真换行、按起止下标切片会
吃掉闭合括号——这类损坏**编译前看不出来**，而且报错位置离真正的病因很远。
2026-11-10 重构这四个脚本时，同一个坑连踩三次（`TextReader`、`hx-probe`、
`buildutil_test.go`），每次都来回修好几轮才发现是转义层的问题。

判断标准很简单：**改动里含反斜杠、引号、或需要按行号/下标切片**——就别用替换。

同理，改完立刻 `go build ./... && go test ./...`，别连着往下写。
这条也写在项目 CLAUDE.md 的「踩过的坑」里。

## 保留的 Python 脚本

`rename_brand.py`、`flatten_pkgs.py`、`m0_spike.py`、`m0_spike2.py` 是一次性
历史脚本（品牌重命名、包扁平化、M0 依赖实测），已完成使命、
文档里有引用，保留作记录。它们**不是**日常入口，不要再往里加东西。
