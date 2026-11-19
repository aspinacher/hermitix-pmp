# 项目重构 2026-11（架构换代记录）

> 2026-11-14 用户的架构级决策与落地。决策表与分期见 `docs/23-重构方案.md`。

## 决策（全部来自用户指令）

| 组件 | 语言 |
|---|---|
| 压测引擎 | Java（JDK 25 LTS，GraalVM CE 25.0.2 就是 JDK 25） |
| 代理服务（执行节点管理） | Rust（不内嵌执行器——经引擎 serve 下发，执行本体唯一） |
| 桌面端 | Rust + GTK4（gvsbuild 运行时） |
| 脚本形态 | 三种 zip 包：jar+配置 / groovy+配置 / lua+配置；**不解压按后缀识别** |
| 协议插件 | C ABI（9 个 DLL 已被 Java FFM 验证共用） |
| 辅助工具 / mock | Go（tools/ 沿用） |
| Go 旧版 | 备份分支 `backup/go-engine`、`backup/go-gtk-desktop` |

桌面曾短暂被要求换 Tauri，随后用户明确"方向错误，还是使用原来的 GTK 方案"——
未产生任何 Tauri 代码，GTK 路线未受影响。

## 分期落地（全部有提交）

| 期 | 提交 | 内容 |
|---|---|---|
| A | 2db9aaf | Zip 包：展开/防 zip-slip/收口/错误列内容（先列再删） |
| B | 2db9aaf | Lua 方言（luaj）：三段 + api/ctx 桥（桥接对象每段一次性传入，防 Globals 串用户） |
| C | 65f21fb | 引擎 serve：HTTP+发现文件（engine.json）；命名管道的诚实边界（JDK 无 CreateNamedPipe，第一版只声明、HTTP 兜底） |
| D | 1b4d343 | Rust 代理骨架：注册/心跳/轮询，经 serve 执行 |
| E | 82b40e0/f98a420 | Rust+GTK4 桌面：三页式；设计页（列表/编辑/保存/新建/启动）+ 运行页（快照/停止）；陈旧发现文件检测（pid 存活性） |
| F | 9b829e6/17d9e1d | 主线切换：Go 引擎移出工作区（备份分支保留）、build.cmd 换代（all = vet+tools+java+rust）、bin 清理 |

## 关键契约（新栈的"接口钉子"）

- **发现文件** `engine.json`：`{port, pipe, pid}`；桌面读 pid 先验存活
  （强杀不触发 shutdown hook，残留文件 = 死端口——桌面侧识别陈旧）
- **脚本 type 三态**：jar/groovy/lua（go 兼容旧写法）；**按后缀推断只在
  未显式写 type 时生效**
- **脚本路径三级解析**：场景目录 → 场景父目录（serve 的 --dir）→ 进程 cwd
  （serve 场景在 scenarios/、jar 在 --dir 根的布局是刚需）
- **serve 错误形态**：`{"error":"..."}`；NotFound=404 / BadRequest=400 / 其它=500
- **停止契约**：control.yaml 一行 stop（CLI/serve/桌面 同一条路径）
- **Groovy 撞名坑**：类名不能与文件名同名（Groovy 为脚本文件生成同名类）

## 踩过的工具坑（写代码前先看）

- PowerShell heredoc 里的正则转义会塌（`\s` → 变量），JSON 字段读取
  刻意用 indexOf 字符扫描
- edit 工具对 `<`/`&` 实体有吞字风险（html 转义函数被吞过）——改 Java
  用 python 脚本整段替换更稳
- PowerShell 单引号 here-string 不展开 `` `n ``——写多行文件用
  [System.IO.File]::WriteAllLines + 字符串数组
- Map.of 不允许 null 值（NPE）——可空字段用 LinkedHashMap 或字面量
- Cargo.toml 手写易重键；cargo init 后用 edit 而非 Add-Content

## 测试基线

Java `java.cmd test`：170/170。
Rust：agent-rs / desktop-rs cargo check+build 通过，GTK 窗口真机启动验证。
`build.cmd all` = vetAll + buildTools + buildJava + buildRust 全绿。

## F 期之后的演进（2026-11-15，全部有提交与 e2e）

- **SSE 实时流**（7ca1725）：MetricsTap 挂 SinkHub 每秒循环（与 sink/live
  行同源）；**坑**：GET 的 body 是空的，"读完请求体再退订"会让订阅秒退
  ——要挂住线程，写入失败才退订
- **运行中控制面**（bb862c6）：ControlPlane 四指令照抄 Go scheduler；
  轮询按 control.yaml 的 **mtime 防重放**（否则 extendSeconds 每秒重放）；
  "stop: 原因"的冒号后是给人看的，按裸 stop 处理
- **分布式全链**（8f00212 → 5dac242/1d98b8b）：Java Controller（六端点
  逐字对齐 Go protocol）+ 代理 camelCase（serde 必须
  rename_all）+ 完成追踪 + 事件上报 + 指标增量转发 + 终局报表
  （152773 迭代真机验收）
- **zip 包全链第一等公民**（cebba76/1d513e4）：包处理下沉 Runner.run
  （原来只在 main——serve 链路把 zip 当文本读）；finally 收口 +
  removeTree 重试（Windows 新目录被杀软瞬时占用，单遍删除必漏）+
  zip-slip 的 IllegalStateException 也要清部分展开（恶意包探针验证）
- **桌面包跑通**：场景列表双扫 *.{yaml,zip}；GET 参数在 query string——
  server 传完整 URI（getPath() 会剥掉 query，?file= 全空）

## 新钉子（写代码前先看）

- **PowerShell ConvertTo-Json 单键 hashtable 会套一层 {value:...}**——
  多语言联调先确认"谁序列化的"，别追幽灵 bug；测试下发用 python json.dumps
- **Map.of 不许 null**（NPE 在"还没跑过"这种最常见状态炸）——可空用字面量
- **Windows 临时目录删除要重试**；新进程的 stdout 重定向有缓冲延迟，
  验证行为要用接口查状态而不是等日志

## 冒烟调试新增钉子（2026-11-15 深夜）

- **秒桶水位用单调 seq 不用 ts**：收尾桶与常规桶可能同秒,
  "ts > since"会把收尾桶永久滤掉;MetricsTap 发号,serve 回 cursor
- **秒桶发射器只发完整秒**——运行最后不满一秒要 SinkHub.flush
  (synchronized 防与循环双发),Runner 结束时调用
- **task_finished 必须在收尾补拉之后**——"完成"的语义含"指标已收完"
- **冒烟别用 bin/ 里的快照二进制**——只 cargo build 后 bin/ 是旧的,
  测的不是刚改的代码;优先 target/release
- **对照前必须重读**——轮询循环里的旧值拿去对照全是假阳性

## L4 复审意见已落地（2026-11-15）

docs/20 §9 的两项用户既定意见在 Rust 桌面完成:
- 9.1 经典框架(6a138bc):PopoverMenuBar(文件/运行/查看,gio 动作挂
  app 组)+ StackSidebar 导航 + 状态栏地址段;"延长 60 秒"走控制面
- 9.2 表单化设计(a575617):设计页第一 tab 是表单(spin/combo 调参),
  保存 = 结构体生成 YAML;YAML 降级只读高级视图;scenform 模块 4 项
  单测(desktop-rs 首次 cargo test)
**教训**:GTK 闭包共享控件的正确形状是把 `let fw = fw.clone()` 提到
connect_clicked **之前**(move 闭包会把原 Rc 抢走,闭包内再 clone 已晚)

## 运行页 2×2 落地(8d93fd2)

SSE 帧扩展 tps/avgMs/p95Ms(观测口径:closed 模式无目标 TPS,不发明);
运行页 Grid 2×2 曲线(TPS/avg/错误率/迭代)+ 关键数字列。
**教训**:PKA_CONFIG_PATH 一丢,gtk4 的 cairo/gio/glib 全线编译失败,
报错面目全非——先查环境再猜代码。

## .gitignore 编码事故(7257ac7 修复)

PowerShell 的 Add-Content/Set-Content **以控制台 GBK 写中文**——追加
中文注释进 UTF-8 文件就是埋雷,直到某次 Set-Content 整读重写把
*.exe//bin/ 等模式全损坏(bin/out 突然变成未跟踪才暴露)。损坏在
仓库里潜伏了 20+ 提交。**修法**:从最后一个合法 utf-8 版本
(37f00ad)重建 + 枚举期间全部追加项,python utf-8 一次性写入。
**纪律**:改含中文的 .gitignore/.md 一律 python(和改 Java 同理)。

## GTK 单实例陷阱(0fe5302)

GtkApplication 同 app_id 的第二次启动**委托给运行中实例后干净退出**
(exit 0、无 stderr)——e2e 里"桌面启动即退"全是被委托的假象,不是崩。
**验证 GTK 桌面必须先收掉运行中的实例**(或临时改 app_id);
评审桌面是长驻的,自动化验证前先 `Get-Process hermitix-load-desktop` 检查。

## C/S 远程引擎(2026-11-15 用户拍板,11d9ff9)

架构定位:**引擎=唯一事实源**(场景/脚本/数据/产物全在引擎工作目录),
桌面=纯客户端;支持远程连接(token 鉴权)。脚本工作台(编译/版本/
打包)全部在服务端——C/S 正确分层。

- serve --token:Bearer 鉴权(ping 豁免);token **带外分发**不进发现文件
- 发现文件加 dir 字段(本机免上传判据;预留)
- 桌面:菜单文件→连接引擎…(地址+令牌,ping 探测后**运行时替换**
  客户端——AppState.client 是 RefCell,菜单闭包读法
  `&*st.client.borrow()`,普通闭包 `state.client.borrow().clone()`)
- 脚本工作台:compile(javac 经 `java -m jdk.compiler/...Main`——
  **jlink 运行时没有 javac.exe 但含模块**,这样装包也能编译)/
  versions+restore(.versions/ 快照)/ package(zip 含 .dat 与源码)
- **GTK 验证前必查单实例**(同 app_id 第二启动=委托后 exit 0 假象)

## 终态(2026-11-15 下午,全部有提交与 e2e)

- **LoadRunner 对标三件套**:脚本组表格(70ba561)/Vuser 状态数字墙
  (bc0800b——引擎真实跟踪 run/done/init_failed,AtomicReferenceArray)/
  实时事务表(dd53865——快照扩 tx 数组,2s 轮询)
- **三大界面定稿**(438e4c1,用户拍板):脚本/场景/结果;场景页含
  运行监控+执行机两个元素 tab;启动成功自动切场景页(f1be039——
  **闭包捕获 state 引用会逃逸,要克隆句柄**)
- **C/S 执行机管理**(07f435b→532c3ae):执行机页(Controller 地址/
  代理表格/5s 刷新)+ 分发当前场景 + **分发后自动轮询汇聚报表**
  (跑完自动出,5s×120 上限)
- **安装包**:目录按动线规划(50d2235——app 只读/workspace 按
  scripts/scenarios/out 分区/logs/;升级只换 app+runtime)+ 开箱
  jar 场景(d436f56)+ jdk.compiler 模块(9ade317——工作台编译
  走 java -m,jlink 必须含)+ **出包前置五步全验门槛**(34184fb)
- **新建场景向导**(eda5aab):名称/目标URL/用户/时长一屏 → 生成
  脚本+场景 → 自动填充表单。**GTK 闭包教训:调用捕获的 &Option<T>
  的方法触发 'static 约束且报错不指名变量——owned 克隆进闭包**
- **三语 i18n**(fbb06b0+becda72):i18n.rs 以简体原文为键查表
  (简/繁/EN ~71 条),语言菜单切换持久化 .hermitix-load-ui.json;
  已渲染控件重启生效(动态重译首版不做);**表条目含中文引号要转义**

## 待办（下一段工作）

- 界面重构：设计基准改 LoadRunner（docs/界面重构/界面方案.md，2026-11-17 拍板）；旧布局 L4 复审并入重构分期
- otlp sink：延后（决策记录在 CLAUDE.md 边界节——需 protobuf jar）
- ~~分布式 samples 转发~~：已完成（c7c0a76 秒桶增量含样本、汇聚差值 0）——旧待办是历史包袱
- 协议 jar 插件化：取代 C ABI，全协议目标对齐 LoadRunner（docs/协议插件/，2026-11-17 拍板）
- serve 优雅停机改造：build.cmd desktop 强杀致 engine.json 残留（docs/桌面起跑/起跑记录.md 收尾核查）
- 命名管道：保持 HTTP 兜底（诚实边界）
