# hutil — Hermitix 工具链（Go 版）

把原 `tools/` 下 29 个 Python 工具（5871 行）迁到 Go 的落地批次。
**目标（用户 2026-11-11 提出）**：测试/工具代码用 Go 实现，最终移除全部 Python。

## 现在有什么

```
tools/hutil/
├── README.md                   # 本文件
├── go.mod                      # module hermitix/hutil
├── main.go                     # 总入口：一个二进制 + 子命令
├── internal/                   # 内部包（外部不可 import）
│   ├── paths/                  # 仓库路径常量 + 六模式清单（原 paths.py）
│   ├── encdec/                 # 输出解码（原 _smart_decode，含踩坑修正）
│   ├── ports/                  # 端口三件套：Holders/InUse/WaitPort
│   ├── proc/                   # 进程收尾：两级 terminate→kill
│   └── mvn/                    # Maven 调用封装（原 maven.py）
└── cmd/                        # 每个子命令一个包
    ├── build/                  # Maven 构建统一入口（compile/test/package/…）
    ├── cov/                    # 覆盖率汇总（读 jacoco.csv）
    └── checkall/               # 一键跑齐全部守卫（发布前自证）
```

## 怎么跑

```bash
# 方式一：go run（与 loadclient/testkit 同形）
(cd tools/hutil && go run . build compile)

# 方式二：先构建再跑（重复调用更快；产物落 .tmp/，与 loadclient/testkit 同规矩）
(cd tools/hutil && go build -o ../../.tmp/hutil.exe .)
.tmp/hutil.exe build compile
```

```bash
.tmp/hutil.exe                        # 列出子命令
.tmp/hutil.exe build --help           # build 的用法
.tmp/hutil.exe build compile          # 编译
.tmp/hutil.exe build test             # 跑 592 个单测
.tmp/hutil.exe build test             # 跑全量单测
.tmp/hutil.exe build package -P micronaut -P quarkus   # 宿主构建
.tmp/hutil.exe build clean            # 与 package **必须分开调**，见下
.tmp/hutil.exe build coverage         # 测试 + jaCoCo 报告
.tmp/hutil.exe build java-version     # 检查 Java
.tmp/hutil.exe cov                    # 覆盖率汇总：哪些类分支没覆盖
.tmp/hutil.exe cov --all              # 连 100% 覆盖的类一起列
.tmp/hutil.exe cov <关键字>           # 只列类名含该关键字的
.tmp/hutil.exe check-all              # 一键跑齐全部守卫
```

## 迁移进度（第 1、2 批）

| 状态 | 内容 |
|---|---|
| **已迁（第 1~4 批·进行中）** | 骨架 + `internal/*`；`build`、`cov`、`check-all`、`packaging`、`new-protocol`、`docs`、`tmp-clean`、`e2e-smoke` |
| **待迁（第 5~6 批）** | `e2e_smoke` / `e2e_extensions` / `restart_check` → `check_lang` / `parity_check` / `load_test` / `container_perf` / `capacity` / `e2e_lang_stub` / `gen_declarative` → `git_helper` / `rename_project` / `tmp_clean` / `run` 等零散件 |
| **终点** | `git rm` 全部 `.py` |

`check-all` 已能**真跑**已迁的那几个守卫（当前 2 PASS / 3 PENDING），未迁的标 PENDING
并告诉你去跑哪个 Python 模块。

`check-all` 会把**未迁移**的守卫显示为 `PENDING`（而非 FAIL）并告诉你去跑哪个 Python 模块。
这是刻意的：迁移期两条工具链并存，把"还没迁"算失败会让整条命令恒红，然后被当成噪音。

## 三条刻意的设计决定

### 1. 一个二进制 + 子命令，而不是 26 个 `main`

26 份启动样板 = 26 处可能各自漂移的 UTF-8/退出码/路径处理。
本项目已经在 Python `build.py` 上为此栽过两次（用了不存在的 `parser._choices`；
`return 2` 被 `sys.exit` 吞掉）。集中一处，修一次全生效。

### 2. `clean` 与 `package` 是**两个子命令**，连写会报错

`build clean package` 会被明确拒绝并提示正确写法（exit 2）。
这条是 2026-11-10 在 Python 侧修过的坑：仓库曾有 6 处文档教这条跑不通的命令，
其中 `README.md` 的第一条命令就是它。Go 侧**一开始就不允许**。

### 3. 退出码三分：0=成功 / 1=失败 / 2=参数错

调用方与 CI 需要区分「构建失败」和「你参数敲错了」。

## 从 Python 迁来时保留的三条硬结论

| 结论 | 出处 |
|---|---|
| `wait_port` 阈值**不设全局默认**——三个调用方各自标定过 | memory「等待逻辑别自己发明」 |
| 输出解码**不静默**：非法 UTF-8 带 `[解码:replace]` 标注 | memory「静默替换会把乱字洗成可读文本」 |
| 进程收尾**两级**：terminate → 超时再 kill（ShutdownHook 最坏 30s） | 《平台公共/00》L-4 |

## 离线可构建

**零第三方依赖**（只用标准库）。这很重要：`golang.org/x/text` 不在本机模块缓存里，
而「无公网环境必须离线可跑」是硬约束。因此 GBK/cp936 解码**刻意没有实现**——
理由见 `internal/encdec/decoder.go` 的注释（Python 侧那三级回落其实从未生效）。

```bash
GOPROXY=off go build ./...   # 应成功
```

## 测试

```bash
cd tools/hutil && go test ./...
```

已含**反向注入验证**（不是摆设）：

| 注入的退化 | 结果 |
|---|---|
| 去掉 `encdec` 的 `[解码:replace]` 标注 | 2 条测试立刻变红 |
| 去掉 `cov` 的 BOM 剥离 | `TestReadAll_剥掉BOM` 立刻变红 |
| 把 `checkall` 的「pending 当失败」 | 2 条测试立刻变红 |

> 第三条是**返工过的**：第一版测试自己重数一遍结果集而不调 `summarize`，
> 注入退化后**依然全绿**——典型的"路径记住了、动作没守住"。改成直接调
> `summarize` / `report` 后才抓住。（正是项目记忆里「测试必须验证有牙」那一条。）

## 一个 Go 语法的坑（踩过，别再踩）

**Go 不允许字符串中部出现字面 U+FEFF（BOM）**，编译报
`illegal byte order mark` / `invalid BOM in the middle of the file`。
要写 BOM 常量必须用转义形式（`"﻿"`）。
本模块曾因写入字面 BOM 而编译失败三次，现以此形式固定。
