# desktop · hermitix-seed 桌面端（Rust + GTK4）

> 2026-11-15 用户拍板（原 `docs/26` §40，已归档）：桌面端从 JavaFX 迁到 Rust + GTK4，
> 并改为 **C/S**——本目录是**客户端**，造数引擎（Java，`hermitix-seed serve`）是**服务端**。
> 桌面端职责收窄为**配置管理**：脚本/实体/字段/参数的查看与编辑、预览、触发运行、看产物。
> 造数逻辑一行都不在这里——引擎 REST 接口（原 `docs/18` §6，已归档；现以代码 `/api/*` 契约为准）是唯一通道。
> 设计 authority ＝ 根 `../../docs/` 六册树（seed 对应件：03 册 M12 造数域册）。

## 运行

```bash
# 1) 起引擎（Java 侧）
tools/bin/hx-run serve -w . -p 8080

# 2) 起桌面端（Rust 侧；地址可用第一个参数覆盖）
cd desktop
cargo run                    # 默认连 http://127.0.0.1:8080
cargo run -- http://127.0.0.1:18080
```

## 依赖（本机已具备，2026-11-15 实测）

| 依赖 | 版本 | 来源 |
|---|---|---|
| Rust | 1.100.0 | `~/.cargo` |
| GTK4 | 4.24.1 | winget gvsbuild（pkg-config 自动定位） |
| libadwaita | 1.10.0 | 同上 |

Windows 分发：把 gvsbuild 的运行时 DLL 随包带走即可（原 `docs/26` §40 DKT-03，已归档）。

## Windows 上「只有一个窗口」的两条硬规矩

2026-11-15 用户反馈「不应该有两个窗口」。排查后落到两条，都是 Windows 平台特性：

1. **`#![windows_subsystem = "windows"]`**（main.rs 顶部）：Rust 可执行文件默认是
   **控制台子系统**，Windows 启动时会为它单独建一个控制台窗口——用户看到
   「GTK 窗口 + 控制台」两个。设为 GUI 子系统后不再有（代价：println/eprintln
   输出无处可去，调试时改用日志文件）。
2. **代启引擎加 `CREATE_NO_WINDOW`**（launch.rs）：`hx-run serve` 是控制台子系统
   程序，虽已把 stdio 三重定向，仍显式压掉子进程可能弹出的控制台窗口——
   **双保险**（实测 conhost 增量 = 0）。

另外：所有 Dialog 必须挂 `transient_for(主窗口)`；不挂的是独立顶级窗口，
任务栏上多一个图标，用户眼里同样是「两个窗口」。

## 排版约束（修「字体溢出窗口」缺陷的规矩）

JavaFX 版的三个溢出源，这一版从控件选型上规避，**改 UI 时照这几条来**：

1. 单行文本（状态栏、列表项、表格单元格）一律 `ellipsize = End`——
   超长省略号，绝不撑宽窗口；
2. 表格列 `resizable + expand`：用户可以自己调列宽，但默认全部等比占满；
3. 多行文本（预览区）`wrap = WordChar` + 外层 `ScrolledWindow`（横竖都可滚）；
4. 对话框内容装进 `ScrolledWindow`：参数再多也不顶破屏幕；
5. 窗口有 `default-size`，但**不设**固定尺寸——用户可自由缩放。

## 分工

| 文件 | 职责 |
|---|---|
| `src/main.rs` | GTK 窗口与控件、按钮回调（只做渲染与转发） |
| `src/engine.rs` | 引擎 HTTP 客户端（发请求、翻错误）；**唯一**的服务端通道 |
| `src/model.rs` | 引擎响应的数据形状（serde）；字段缺失/改名在这里暴露 |

## 接口（现用）

`/api/health`、`/api/scripts`、`/api/scripts?name=`、`/api/generators`、
`/api/params`（读/写）、`/api/preview`、`/api/runs`。
缺的（如 `/api/check`、批次列表）登记在原 `docs/26` §40 DKT-01（已归档），先复用再补。

## 与 Java 引擎的关系

引擎（`pom.xml`）**不再带 JavaFX**：`gui` 包只剩纯逻辑的 `WorkspaceViewModel`
（单测继续守），JavaFX 外壳已删除。桌面端与引擎之间只有 HTTP——
因此本 crate 的测试策略是「对 `/api/*` 契约做断言」（起引擎后用 `--smoke` 类脚本打），
窗口渲染部分本机人工验证。
