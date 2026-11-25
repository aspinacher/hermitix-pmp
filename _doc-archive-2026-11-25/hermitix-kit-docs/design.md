# hermitix-kit 设计说明(P1 骨架)

> 2026-11-18 · P1 阶段产出 · 命令框架对标 cobra 官方模式(https://cobra.dev,root + AddGroup 分组 + AddCommand),内核提炼自 hermitix-seed tools 蓝本。

## 设计第一原则:适配更多项目

- 项目定义全部在 `config/projects.yml`(名称/路径/构建器/模块/命令映射),核心代码零项目知识;
- 新增项目 = 加一段配置;新增构建器 = `cmdutil.defaultBuildCmd` 加一条缺省命令 + `config.allowedBuilders` 加一个白名项(两处齐了才算完整支持);
- 命令实现与项目定义彻底分离:`cmdutil` 只装配,`project` 只查表,`exec` 只执行,`memguard` 只守护。

## 蓝本提炼对照(hermitix-seed tools → hermitix-kit)

| seed(buildutil / hx-*) | kit 位置 | 处理 |
|---|---|---|
| FindJdk25(~/.jdks 名含 25) | internal/exec/find.go | 原样提炼 + HX_JDK25 环境变量覆盖 |
| FindMvn(~/.m2/wrapper/dists glob) | internal/exec/find.go | 原样提炼 |
| RunForward(退出码透传) | internal/exec/run.go RunLogged | 增强:stdout/stderr 同步落盘 .tmp/ |
| ChildEnv(JAVA_HOME + PATH 前置) | internal/exec/run.go | 原样提炼 |
| MergeMavenOpts(UTF-8 注入) | internal/exec/run.go | 原样提炼 |
| ForceUtf8 / SetConsoleUtf8(65001) | internal/cmdutil/console_*.go | 原样提炼 |
| 退出码契约(缺环境 = 2,不悄悄退 0) | internal/cmdutil/root.go exitCodeError | 保留 + build 透传子进程码 |
| hx demo / groovy 冒烟 / seed 路径假设 | 不搬 | seed 专属;P2 以 domain 命令形态回归 |
| hx-edit / hx-file(规格驱动编辑) | 不搬(P2 迁移) | 通用能力强,列底账待迁 |
| 「不用脚本改源码」教训 | 写码方式 | 直接用结构化编辑工具,不跑替换脚本 |

## 降载设计(借鉴技能 mem-skill-dsh 的降载思想,未套用其专属命令)

- `hx build` 前置内存守护:GlobalMemoryStatusEx(Windows)/ MemAvailable(Linux);可用 < 4096MB 拒绝,`--force` 明示覆盖;
- 模块串行执行(不并发起多构建进程);日志逐模块落 `.tmp/`,中断后凭日志定位,不重复跑昂贵命令;
- P1 开发期 go 构建以 GOFLAGS=-p=2、GOMAXPROCS=2 约束并行度(过程约定,不进代码)。

## 退出码契约

0 成功;1 一般失败;2 环境缺失/内存守护拒绝;`hx build` 透传子进程退出码。

## YAML 子集(为何不用 yaml 库)

依赖纪律只允许 cobra + 标准库;projects.yml 的结构是受控的两层 map + list,自写约 200 行子集解析器(报错带行号、未知键拒绝、Tab 缩进拒绝、重复键拒绝)比引入 gopkg.in/yaml.v3 更符合纪律。边界写在 internal/config 包注释,扩展前先改设计。

## .editorconfig 的 Go 例外

规范 §11 要求 UTF-8/4 空格/LF;Go 由 gofmt 强制 Tab,故 .editorconfig 对 `*.go` 单列 indent_style=tab,其余文件 4 空格——特例在此说明,不属偏离。

## P2 迁移对照(2026-11-18 实施记录)

| 蓝本(seed/load) | kit 落点 | 处理说明 |
|---|---|---|
| tools/cmd/hx-file | `hx file read/find/replace/append/copy/delete`(internal/fileops) | 直接迁;验证式替换语义原样(不命中/次数不符退 2 且不落盘);业务失败统一退 2 |
| tools/cmd/hx-deps | `hx deps <g:a>...`(internal/central) | 通用化:坐标改为命令行参数(不再内置 seed 依赖表);新增 3 次重试(网络抖动/5xx),全部失败退 1 |
| tools/cmd/hx-run | `hx seed run` + 通用 `hx run`(internal/runner) | 主类/jar/目标名回传全部进 projects.yml 的 run: 段;JDK25 定位+UTF-8 三件套+jar/classpath 双模式原样;产物缺失自动构建,且过内存守护(新增,降载纪律) |
| tools/cmd/hx-stamp | `hx seed stamp`(internal/runner Stamp) | 比对项目根最新 .java 与 target/*.jar;过期退 1 契约原样;--json 供脚本断言 |
| tools/cmd/hx-smoke | `hx seed smoke`(internal/smoke) | **命令清单进 projects.yml 的 smoke: 段**(steps/serve/setup;占位符 {ws}/{script}/{batch}/{csv}/{fixed});产物依赖解析不到整步跳过(蓝本语义);防呆:产物过期先重建 |
| load tools/lib/sse_probe/main.py | `hx probe sse`(internal/probe) | Go 化;流式直写磁盘;秒数=采集时长(ctx 超时按正常到点);0 字节退 1(比蓝本更严格,已注明) |
| tools/cmd/hx(入口) | kit hx | 已由 P1 骨架取代;P2 补 `hx --version`(v0.1.0,工作令钦定) |
| tools/cmd/hx-probe | hx doctor | 已取代(P1) |
| tools/cmd/hx-edit | 未迁 | P2 待迁(工作令优先级低于 hx-file;单文件操作已被 hx file 覆盖,CRLF 感知逻辑待迁时再提炼) |
| tools/cmd/hx-rename | 不迁 | 工作令定论:存档 |

注册表外置:config/tools.yml 为 `hx tools list` 真实数据源(17 条,P1 占位数据退役);解析走同一 YAML 子集器(config.ParseTools)。
冒烟装配:工作区每次清空重建,setup.copy 从项目内复制样例(如 examples/csv);以「落盘 manifest.json 的批次目录」为准取产物占位符——不解析人读输出(蓝本 demo 同款教训)。

## P2 建议

1. 工具实际迁入:按 `hx tools list` 底账逐个迁,每个工具一个 domain 子命令(如 `hx seed stamp`);
2. 注册表外置:占位数据改读 config/tools.yml,配合各项目登记;
3. `hx run`:封装各项目启动(为 orbit 集成预留统一入口);
4. doctor 增项:MySQL 可达性 / 磁盘余量 / mvnw 优先(项目自带 wrapper 时优先于全局 wrapper);
5. 机器可读输出已预留(--json),orbit 集成时直接消费。