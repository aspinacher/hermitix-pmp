# hermitix-kit

公共辅助工具箱(Go 实现,CLI 名 `hx`)——整合 hermitix-load / mock / seed / orbit 四项目的辅助工具,通用化以适配更多项目(统一技术风格规范 §6)。

- 状态:P2 工具实际迁入完成(2026-11-18),版本 v0.1.0(P2 工作令钦定;`hx --version`)
- 命令模型:`hx <domain> <action>`,domain ∈ {load, mock, seed, orbit, common}
- 依赖纪律:仅 spf13/cobra(及其轻量传递依赖 pflag/mousetrap)+ 标准库;禁重依赖

## 快速开始

```bash
cd hermitix-kit
go build -o bin/hx.exe ./cmd/hx    # 产物 bin/hx.exe(已 gitignore)
bin/hx.exe doctor                  # 环境体检
bin/hx.exe build --project hermitix-mock --module java   # 构建(内置内存守护)
bin/hx.exe tools list              # 辅助工具注册表(数据源 config/tools.yml)
bin/hx.exe file replace <文件> <旧> <新> 2   # 验证式替换:不命中/次数不符即失败
bin/hx.exe deps org.apache.groovy:groovy   # 中央仓库版本查询(带重试)
bin/hx.exe seed run cli run <脚本.groovy> -w <工作区>   # 启动 seed 造数
bin/hx.exe seed smoke              # seed 全 CLI 冒烟(命令清单进 projects.yml)
bin/hx.exe mock run httpServer -b  # 起 mock 挡板(后台;九模式,监控端口预检)
bin/hx.exe mock e2e-smoke          # mock 端到端冒烟(真实进程,40 项基线;先 mock build clean+package)
bin/hx.exe mock cov --all         # 低频动作透传(直调 mock 仓 hutil)
.\scripts\release.ps1 -Version v0.1.0   # 单文件发布:bin/hx.exe 版本注入+zip+sha256
```

> **cargo 模块的 Windows 环境注记(2026-11-18 真构建实测)**:本机 rustup 默认 host 为 `x86_64-pc-windows-gnu`,部分依赖(`windows-sys` 链)构建时需要 PATH 上有 mingw64 的 `dlltool.exe`(WinLibs 包自带);GTK4 桌面 crate 另需 `pkg-config.exe`,并把 gvsbuild GTK4 包的 `bin` 目录加 PATH、`PKG_CONFIG_PATH` 指向其 `lib/pkgconfig`。缺任一项构建失败,报「pkg-config/dlltool ... not found」——属环境缺失,不是 hx 缺陷;`hx doctor` 的 cargo 项只验证 cargo 本体。

## 命令

| 命令 | 用途 | 要点 |
|---|---|---|
| `hx doctor` | 环境体检:jdk25/maven/go/cargo/git/可用内存 | `--json` 供程序消费;必需项缺失退出码 2 |
| `hx build --project <p> [--module <m>]` | 封装 mvn/cargo/go 构建 | 可用内存 < 4096MB 拒绝(`--force` 覆盖);模块串行;日志落 `.tmp/` |
| `hx tools list` | 辅助工具注册表 | **数据源 config/tools.yml**(2026-11-18 起真实数据);`--json` 可选 |
| `hx file read/find/replace/append/copy/delete` | 文件操作单入口(蓝本 hx-file) | 替换是**验证式**:不命中/次数不符 → 退 2 且不落盘 |
| `hx deps <g:a>...` | Maven 中央仓库版本查询(蓝本 hx-deps) | 失败自动重试 3 次;`--rows`/`--json`;全部失败退 1 |
| `hx probe sse <url> <out> [秒]` | SSE 流探针(自 load sse_probe Go 化) | 逐块直写磁盘,进程被杀不丢已收帧;连不上退 2,0 字节退 1 |
| `hx run --project <p> [--target <t>] -- [args]` | 统一启动入口(orbit 集成预留) | 启动方式全在 projects.yml 的 `run:` 段;程序参数放 `--` 后 |
| `hx seed run <target> [args]` | 启动 seed(蓝本 hx-run) | JDK25 定位+UTF-8 三件套+jar/classpath 双模式;产物缺失自动构建(过内存守护) |
| `hx seed serve [args]` | 启动 seed Web 服务 | 等价 `hx seed run serve`(目标名自动回传) |
| `hx seed stamp` | 源码与 jar 新旧比对(蓝本 hx-stamp) | 过期退 1;`--json` 可选 |
| `hx seed smoke` | 全 CLI 冒烟(蓝本 hx-smoke) | **命令清单进 projects.yml 的 `smoke:` 段**;产物过期先重建防呆;`-v` 透传输出 |
| `hx mock run <mode> [args]` | 起 mock 挡板进程(蓝本 hutil run) | 九模式校验(params.runModes);监控端口 19999 预检;`-b` 后台/`-l` 日志;前台 Ctrl-C 两级收尾(退出码 130) |
| `hx mock build <action>` | Maven 构建统一入口(蓝本 hutil build) | test/coverage/compile/clean/package/install/all/java-version;一次一个 action;持重型命令闸;MAVEN_OPTS 缺省 -Xmx2g |
| `hx mock test [选项]` | 全量单测 | 等价 `hx mock build test`;`-t` 类名/`-e` 额外参数/`-P` profile |
| `hx mock e2e-smoke` | 端到端冒烟(蓝本 hutil e2e-smoke) | 真实进程八模式 **40 项基线**;先 `mock build clean` + `mock build package`;日志落 mock 仓 `.tmp/e2e-<mode>.log` |
| `hx mock <低频动作> [args]` | 配置化透传(exec 直调) | 按 projects.yml 的 `actions:` 段直调 mock 仓 hutil(cov/docs/packaging/dist/check-all/... 共 20 项);hutil 产物缺/过期自动 `go build` |

退出码:0 成功;1 一般失败;2 环境缺失/拒绝执行/文件业务失败;`hx build`/`hx run`/`hx seed run`/`hx mock build`/`hx mock run`/`hx mock test`/`hx mock e2e-smoke`/`hx mock <透传>` 透传子进程退出码(130 = 前台服务被 Ctrl-C 停止)。

## 如何接入新项目(只改配置,不改代码)

1. 打开 `config/projects.yml`,仿照现有条目加一段:

```yaml
projects:
  hermitix-yourproj:
    path: ../hermitix-yourproj          # 相对 hermitix-kit 根
    desc: 一句话说明
    modules:
      - name: java                      # 模块名(--module 用)
        builder: maven                  # maven | cargo | go
        workdir: impl/java              # 相对项目根;缺省 = 项目根
        buildArgs:                      # 追加到最终命令后的参数(每行一项)
          - -B
    run:                                # 可选:可启动目标(hx run / hx seed run 用)
      - name: cli
        main: com.bb_docs.hermitix.yourproj.cli.Main
        jar: hermitix-yourproj-1.0.0.jar
    smoke:                              # 可选:冒烟清单(hx seed smoke 同款引擎)
      workspace: target/smoke-ws
      target: cli
      script: scripts/样例.groovy       # {script} 占位符的取值
      setup:                            # 冒烟前从项目内复制文件进工作区
        - copy:
            from: examples/csv/hermitix-seed.yaml
            to: hermitix-seed.yaml
      steps:                            # 逐条真跑;占位符 {ws}/{script}/{batch}/{csv}/{fixed}
        - name: run
          args:
            - run
            - {script}
            - -w
            - {ws}
      serve:                            # 可选:起真实服务探健康端点再关闭
        port: 18077
        health: /api/health
        target: serve
        args:
          - -w
          - {ws}
          - -p
          - 18077
```

2. 验证:`bin/hx.exe build --project hermitix-yourproj --dry-run`、`bin/hx.exe run --project hermitix-yourproj --dry-run`。
3. 完毕——注册表、构建、启动、doctor 全部自动生效,核心代码零改动。

语法是「YAML 子集」(注释/空行/key: value/嵌套块/`- ` 列表;不支持 `[a,b]` 流式、锚点、Tab 缩进),解析器在 `internal/config`,所有错误带行号。

工具底账在 `config/tools.yml`(`hx tools list` 的数据源):name/source 必填,purpose/status 可选。

## 如何新增子命令

1. 在 `internal/cmdutil/` 新建 `xxx.go`,写 `newXxxCmd()`(最小样例参考 `doctor.go`);需要项目数据就走 `loadKitRegistry()`。
2. 在 `root.go` 的 `NewRootCommand` 里 `root.AddCommand(...)`;项目专属命令设 `GroupID`(如 seed/mock 域)。
3. 纯逻辑(参数→结果)放内部包并写单测;命令层只做装配与打印——这样 go test 不依赖本机装没装某工具。
4. 跑质量门:`gofmt -l .` 无输出、`go vet ./...` 0 报错、`go build ./...`、`go test ./...` 全绿。

## 目录结构

```
cmd/hx/             入口(main 最薄)
internal/config/    projects.yml + tools.yml 解析(YAML 子集,报错带行号;run/smoke 段见 runsmoke.go)
internal/project/   项目注册表(查询/模块过滤/kit 根定位)
internal/exec/      工具定位(jdk25/mvn/PATH)+ 带日志的子进程执行(RunLoggedTo)
internal/memguard/  内存守护(4GB 阈值,Windows/Linux 实现)
internal/fileops/   hx file 纯逻辑(验证式替换等)
internal/central/   Maven 中央仓库查询(带重试)
internal/probe/     SSE 流探针
internal/probe/     SSE 流探针
internal/proc/      子进程生命周期(两级收尾/Job 护栏/重型命令闸;自 mock hutil 提炼)
internal/ports/     端口三件套(LISTENING 判据/占用预检/等端口)
internal/netlocal/  本机 HTTP 客户端(显式不走代理)
internal/mockops/   mock 域引擎(run/build/test/e2e-smoke 40 项 + 透传;蓝本 hutil)
internal/runner/    hx run / hx seed run 共享启动引擎(jar/classpath 双模式 + stamp 比对)
internal/smoke/     冒烟引擎(占位符解析/步骤执行/serve 起停探测)
internal/cmdutil/   cobra 命令装配(doctor/build/tools/file/deps/probe/run/seed/mock + 表格/控制台工具)
config/projects.yml 项目注册表(通用化核心;run/smoke 段自 P2 起)
config/tools.yml    工具底账(hx tools list 数据源,P2 起真实数据)
docs/               设计说明与工具盘点
docs/               设计说明与工具盘点
hx.cmd              Windows 转发器:cmd 里敲 hx → bin/hx.exe(与 seed 同款)
scripts/release.ps1 单文件发布:go build 版本注入(-ldflags)→ bin/hx.exe + dist zip + sha256
.tmp/               构建/验证日志(gitignore)
```

## 内核来源(蓝本)

提炼自 hermitix-seed `tools/`(cmd/hx 全家桶 + internal/buildutil,go 实现已验证):JDK25/Maven 定位规则、退出码透传、UTF-8 输出、`.tmp/` 日志。P2 迁移对照表(哪些工具迁成了哪个子命令)见 `docs/design.md`;seed 专属逻辑(demo 工作区、groovy 冒烟细节)不搬,以 domain 命令 + 配置回归。

P2 Wave2(2026-11-18)自 hermitix-mock `tools/hutil`(只读蓝本)提炼 mock 域:高频四动作(run/build/test/e2e-smoke)在 kit 内核(exec/memguard/proc/ports)上原生实现,蓝本 jdk/mvn/proc/paths 与 hx 内核重叠的部分就此收编一处;低频动作按 `config/projects.yml` 的 `actions:` 段配置化透传,不强行重写。e2e-smoke 40 项基线与 hutil 逐项对齐(端口/超时/日志判据均为蓝本实测值)。

## 质量门与版本

- 提交前:`gofmt -l .` 无输出、`go vet ./...` 0 报错、`go test ./...` 全绿。
- 发布:`.\scripts\release.ps1 -Version vX.Y.Z` → bin/hx.exe(-ldflags 版本注入,`hx --version` 自证)+ dist/hx-<版本>-windows-amd64.zip + .sha256。
- 语义化版本:当前 v0.1.0(P2 工具迁入);破坏性配置变更 → 次版本 +1。
