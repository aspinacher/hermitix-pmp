# Memory Index

> 项目记忆在 `<repo>/.claude/memory/`（随 repo 走）。本文件只是**索引**，内容在各条目文件里。
> （历史上曾因 rebuild 把记忆带进四条 `framework/*` 分支而五处各存一份；2026-11 宿主方向
> 并入 `framework/<宿主>/` 子目录后此问题消解。冲突时以 CLAUDE.md 为准。）

## 走查方法与纪律

- [走查须先实测再下结论](code-review-verify-before-claiming.md) — 4 条读码推断被实测推翻；"volatile+无锁"与"进程收不掉"是误报高发模式；构造不出复现场景就别下缺陷结论
- [走查纪律已成文](code-review-verify-before-claiming.md) — `docs/大模型使用规范-项目适配.md` **附录 C**，接走查类任务先读它（含高频误报模式、修完再审一轮、测试有牙两等分）

## 本次走查的实测结论（健全设计，勿轻改 + 已修缺陷）

- [健全设计清单 + 已修缺陷 + 各子系统审查结论](hermitix-verified-strengths-and-defects.md) — **514 测试全绿 / e2e 14/14**（**2026-11-06 时点**；现值见《大模型使用规范-项目适配》C.4）。含：proxyServer 的实现坑、配置层 24 条测试对应率 100%、金融编解码器未覆盖行判据、zip-slip 三形态、Buffer 引用计数与并发正确性结论
- [三端一致性现状与差异清单](three-end-consistency-status.md) — 差异清单在《多语言重构/08》**§九**（D-1~D-4 已全对齐）；**「已解决」标称常只落在一个端**（本轮 T-1/T-2/J-2/J-3 皆然）；延时（pacing）全模式三端齐 + 性能模型
- [三端 `/metrics` 绑定地址曾不一致（Java 侧已修）](metrics-bind-inconsistent-3ends.md) — Java 实绑 0.0.0.0 却印「127.0.0.1」、Go/Rust 只听本机 ⇒ 容器里 Prometheus 抓不到。已加 `hermitix.metrics.bind`（空=0.0.0.0=历史行为）+ Java 日志改印实际地址；**Go/Rust 侧在 preview 分支，尚未核**

## 走查产出的 issue（本地，`gitignore` 忽略）

- `.scratch/review-20261101/` — 4 个已修缺陷（短路记录失真 / 204 降级 / MQ 埋点泄漏 / 出站 Channel 漏关）+ 2 处重构 + **5 个"审过无缺陷"的结论** + 8 条判据 + 3 个自踩坑
- `.scratch/proxy-interceptor/issues/` — 拦截式转发引入的两个缺陷（01 记录失真 / 02 204 降级）

## 从旧处并入（2026-11-07；旧处 `~/.claude/projects/<slug>/memory/` 已与仓库分叉）

> 背景：harness 默认记忆处与本仓库 `.claude/memory/` **各存一份、内容互不相交**。按本仓约定（CLAUDE.md）
> **以仓库处为准**，故把旧处仍成立、且未被 CLAUDE.md 覆盖的条目迁入本处。**写记忆请只写本处。**

- [代码走查方法清单](code-review-checklist-hermitix.md) — 探针验证 / 注释对照行为验真 / 编号引用反查 / 配置三方核对 / 指标单位惯例；**+ 改公共函数先 grep 调用方**（wait_port 那次给 MQ 发 HTTP 的回归）/ **双保险结构下单层注入证不了有牙**
- [验证适度原则](verification-lean.md) — 小改动只做针对性验证；全量 e2e 仅大改动或用户要求时跑（用户 2026-09-20 反馈）
- [删除被权限拦住时先请求授权](deletion-permission-ask.md) — 删文件被权限拦截就停下问用户，别反复重试同一删除（用户 2026-10-01 反馈）
- [文档交付偏好：要设计方案分册](docs-design-scheme-preference.md) — 按一级菜单分册 + 补齐架构/数据模型/接口/权限/非功能维度；分册形态已演进为根 ../docs/ 六册树（2026-11-27 勘误）
- [重构不兼容旧代码](refactor-no-backcompat.md) — 用户 2026-09-27 定：旧名/旧表结构直接换掉，不写迁移与兼容读分支
- [管台已彻底移除且不再规划](no-manager-console-forever.md) — 2026-10-11 用户明确本项目不需要管理台；管台残留全清
- [压测基线与 e2e 竞态](perf-baseline-and-e2e-race.md) — **容器化 4C8G 基线表 + 何时必须重测 + 测量纪律**（改请求路径/换机器/跨天都要重测；`--repeats >=3`、报收益须复现第二次、疑点先看指标是否配套、判端口看 LISTENING）；三协议拐点（Python 口径）+ Go 客户端 184k；e2e 等「热加载已启动」；EmbeddedChannel ChannelId 坑

> **未并入（理由）**：`llm-runtime-rules` / `git-via-python-helper` / `claude-config-split` / `tools-python-scripts` 已并入
> `~/.claude/CLAUDE.md` 或本仓 CLAUDE.md（重复）；`local-index-on-demand`（`docs/索引/` 本仓不存在）、
> `release-version-status`（v0.0.3 过时且与 CHANGELOG 的 gogs 主机结论冲突）、`zip-group-packaging-todo`（已由 CLAUDE.md 覆盖）
> 均不并入；`framework-*` / `manager-*` / `menu-db-driven` / `plugin-*` / `project-*` 为**已作废**条目（旧处索引亦已划掉）。
>
> **旧处已归档**（2026-11-07）：`~/.claude/projects/<slug>/memory/` **整体移入**
> `~/.claude/archive/hermitix-memory-old-20261107/`（23 文件，可整体移回）。**自此本仓 `.claude/memory/` 为唯一记忆处。**


- [Windows 上 urllib 会读注册表代理](urllib-reads-windows-proxy.md) — 打 127.0.0.1 被送公司代理拿到 ConnectionRefused，而 raw-socket 同刻直连成功；测试工具须 `build_opener(ProxyHandler({}))` 显式绕过。排障先分层验证（socket / HTTP 客户端 / 服务），别先改最可疑的 netty
## 协作与工程判据（踩过坑换来的）

- [该重构就直接重构，别让用户做选择题](decide-yourself-dont-ask-everything.md) — 用户 2026-11-09：「不要总是让我决策，自行根据收益直接决策」；工程选择自己拍板并说理由，只对**对外可见/不可逆**动作请示
- [git-bash 改写了以 `/` 开头的参数](msys-path-mangling.md) — `--path /api/x` 被改成 `C:/Program Files/Git/api/x` → 全错误 0 req/s；传 URL 路径给工具须加 `MSYS_NO_PATHCONV=1`
- [子进程资源护栏与 OOM 连坐事故](subprocess-resource-guardrail.md) — 未限并发 `go test` 峰值数 GB ⇒ 编译器 OOM 自杀 ⇒ DSH Job 清理二次崩、连坐宿主；**跑重型命令先看余量、一律限并发**（go `-p 2`+GOMAXPROCS=2、Maven `-Xmx2g`）；hutil go.mod 零依赖 ⇒ Windows 上限用 stdlib syscall 直调 Job Object，不引 x/sys

- **新增模式必查入口不止一个**：`HermitixApplication` 之外的三个宿主 `boot/*Application` 各有自己的 `switch(mode)`，漏注册会让该模式下启动即失败（实测踩过：proxyServer 三通道全漏）
- **测试放对包**：断言 protected 方法时测试类必须与实现**同包**（如引擎的 `describe*` 在 `mock.server.engine.proxy`）；放 `mock.server.proxy` 编译不过
- **配对型资源只有漏斗式不会漏**：HTTP handler 是漏斗式（`end` 只在唯一出口 `sendResponse` + `REQ_CTX` 幂等），TCP/MQ 是枚举式（每出口各写一次）——**漏一个出口就漏一对**。判据：看到按出口逐条写的 end/close/free，就问"新增一个出口会怎样"
- **硬规则：中文内容只走 Write/Edit 工具，绝不进 bash heredoc**（2026-11-02 立）。
  本会话在 heredoc 里写中文段**连坏 7 次**：全角逗号括号被吞、`{}\n` 被写成真实换行、
  `C:\nginx` 的 \n 成回车、混入 í / 韩文字符 / U+FE0F 变体选择符。
  每次都是复查才发现，虽未造成提交级损失，但频率已证明**这是我的默认失误模式**。
  → 执行：Python 脚本里要写中文 → 先用 Write 工具写文件再执行；要给 git 传中文信息 → Write 写
  `.tmp/*.txt` 再 `-F`；**任何时候都不在 `<<EOF` 块内出现中文**。写完必须 utf-8 strict 自检
  （数 `chr(0xFF0C)` 是否为 0 是最强信号）。
- **别为「只影响日志质量」的 guard 写测试——它不可观测**：我给 `registerRoute` 的两处
  拒绝分支（config 为空 / main 缺失）补了测试，把 guard 短路成 `if (false)` 后**测试依然全绿**。
  原因：去掉 guard 后 `Files.exists(resolve(null))` 抛 NPE，被同一个方法的外层
  `catch (Exception)` 捕获、同样 return——**最终行为完全一致**，guard 只影响日志好看程度
  （干净 WARN vs ERROR+堆栈），而那恰是测试最难断言的东西。
  → 已把这两条测试**删除**而非留下（ toothless 测试比没有更糟）。
  **判据：写完测试先问「这条断言区分了什么行为差异？」答不上来就别写。**
- **批量 `update-ref` 到同一目标是危险的——它会静默清掉各分支的独立提交**：
  2026-11-02 我想把三条 lang/* 对齐到 main，写了 `for h in go rust openresty; do update-ref refs/heads/lang/$h refs/heads/main`，
  结果把 lang/go（270a7a9）和 lang/rust（3dc622e）两个骨架提交也重置掉了。
  救回方式：**远程是权威**——`ls-remote gitee refs/heads/lang/go` 拿到真实 tip 后 update-ref 恢复，
  并用 `ls-tree` 核验文件内容完好（不只是 SHA 对）。
  → 纪律：**「对齐到 main」只适用于基线型分支（framework/*），绝不能批量用于有独立提交的分支**
  （lang/* 是并行实现，各自演进）。要么逐条确认、要么用 `--dry-run` 的等价物先打印计划。
- **worktree 里干活，文件路径与 cwd 必须显式核验**（踩过五次，2026-11-02/03 各一轮）：
  **判据：每条 `cd`/Write/Edit 之前先 `pwd` 或确认目标绝对路径**；事后 `git status`
  在**两个仓库各跑一次**（worktree 与主库），发现 `?? xxx/` 出现在不该在的那侧就是漂移。
  典型后果：文件写进 main 而非 worktree；`lua/fixtures` 建在 main（其实分支才该有）；
  以及覆盖 main 的 `.gitignore`。清理时先 `find <dir> -type f` 确认是否真为空再删——
  今天就有个 `lua/` 目录"看起来是空的"实则含一份余弦 fixture，删前比对过分支里那份一致才动手。
  历史三次：
  ① 把 Rust 文件写进了 main 而非 worktree（cwd 漂移，`git status` 才发现，清除）；
  ② Write 工具覆盖了 **main 的 `.gitignore`**（只写了 2 行 Rust 规则，78 行规则全丢，
     `__pycache__` 等随之暴露）——`git checkout -- .gitignore` 恢复；
  ③ 在 worktree 里再 `worktree add` 造出**嵌套 worktree**，prune + 删目录才清掉。
  → 纪律：**每次 Write/Edit 前先 `pwd` 或核对该文件所属仓库**；提交前 `git status`
  看清有没有多出不该有的文件。用绝对路径写文件（本会话已有的路径规则）同样适用。
- **伪造失败前，先确认「失败手段」在目标平台真的有效**：我想测「清理失败不影响记录」，
  把过期文件设成只读来制造删除失败——**Windows 上只读并不阻止删除**，于是该测试永远
  走不到失败分支，`pruneOld` 真抛异常它也会绿。
  → 与「假绿比假红危险」同源：那个是时间边界掩盖退化，这个是失败手段本身失效。
- **「连接被拒」十有八九是对端没起来，不是网络问题**（2026-11-03 栽两次）：nginx 报 `connect() failed (111)`，看着像容器网络不通，实际是**挡板进程根本没在跑**——一次是上次泄漏的进程占着端口导致新的起不来，一次是 `tools.run` 在 worktree 里跑（找不到 `target/*.jar`）。**判据：先 curl 直连宿主机确认对端活着，再怀疑容器网络**。已在联调测试里加端口预检直接告诉你占没占，别让症状漂到链路层。
- **断言与实现不符时，先怀疑自己的期望**（同日又栽）：`limit_except` 我想成回 405，实测 nginx 回 **403**；给 GET-only 的交易路由发 POST 却期望 200。「我以为」不是依据——**跑一次拿到真实状态码再写断言**。这与「反向注入前先确认退化真生效」是同一条纪律的两面。
  两者都让「已验证有牙」变成空话。**判据：写完制造失败的代码，先单独跑一次确认它真的失败了**，
  再拿它去验证产品代码。
- **偶发失败但复现不了时，写「疑似 flaky 未能定位」，别静默当通过**：2026-11-02 连续三次全量，第二次 1 失败、第一/三次全绿，surefire 报告已只保留最后一次、查不到失败痕迹，最终无法定位是哪条。提交信息里如实写明了这一点。
  后续追查（同日，仍未复现）：全量连跑 3 轮 1497 次执行 0 失败；再对 10 个含
  `Thread.sleep`/并发原语的测试类各跑 3~5 轮（约 1100 次执行）仍 0 失败；
  fixed-port 冲突假设也已排除（`ServerStarterLifecycleTest`/`ConfigLoaderTest` 的
  `11000` 只是断言默认端口值，不 bind）。**结论：无法定位，已停止追查**——
  继续投入的边际收益低于成本，且它不影响任何已合入修复的正确性。
  → 纪律：**「三次里两次过」不是通过**。至少：再跑一次确认、把现象写进提交信息、别让「可能是环境抖动」变成默认解释。测试基线的数字要能复现才算数。
- **`SimpleChannelInboundHandler` 收尾会释放消息体，续传必须改道**（2026-11-02，扩展层接入时实测）：在 `channelRead0` 里调 `ctx.fireChannelRead(request)` 放行给下一个 handler，等 `channelRead0` 一返回，Netty 就把 `FullHttpRequest` 的 buf release 了——后续 handler 拿到 refCnt=0，一读内容就 `IllegalReferenceCountException`。**接法：覆写 `channelRead`，不处理的分支直接 `ctx.fireChannelRead(msg)` 并 return，处理的才 `super.channelRead(ctx, msg)`**。续传路径不经 `channelRead0`，故不发生释放。（新增 `ExtensionHttpHandlerPassthroughTest` 4 条守这条，反向注入"不续传"→3 失败+1 错误。）
- **「等端口通」会等到别人家的进程上**：起真进程做 e2e 时，`wait_port` 只证明"有人在听"，不证明"**我的**进程在听"。上次残留的挡板还占着端口时，后续所有断言都打到旧服务上——症状是"代码全对却各种 404/空"，比缺陷更难查。**判据：起进程前先确认端口干净 + 轮询里加 `proc.poll() is not None` 即退出**。同类坑还有：等服务就绪的标志行必须在"装载完成"那条上（等构造函数打的"已启用"会早一步，`/__api` 自然是空）。
  **已从「经验规则」升级为代码强制（2026-11-09，两次都是实测复现后修的）**：`tools/dev/e2e_smoke.py` 的 `start(mode, port=..., results=...)` 起进程前先 `port_holders(port)`，占用即记一项 FAIL 并指出 PID、返回 None；`tools/run.py` 也加了监控端口 19999 预检（占用则 exit 2）。**修的时候踩到两个选择，别再选错**：① 记 FAIL 而**不抛异常**——`main()` 顺序调各 check 无 try 包裹，抛异常会中断整个流程让后面模式全不测；② 端口要按模式分——http/mq/tcp/proxy 预检业务端口，job/war 无业务端口、预检的是**共用的 19999**，措辞必须写「监控端口」否则会让人误以为 job 有端口要求。
- **在 `channelRead0` 里放行 vs 覆写 `channelRead`**：见上条，别再选错。
- **「假绿」比「假红」危险**：验一处修复时我把摘路由那行短路成 `if (false)`，测试**依然全绿**，据此差点以为"这段代码可有可无"。真相是**测试自身的时间边界掩盖了退化**——前移 mtime 只给 +30s，`latestMtime` 毫秒级判定把它判成「未变」，压根没走到被测代码；改成 +3600s 后同一退化立刻让测试变红。
  → 判据：**验有牙时若退化仍绿，先怀疑'退化根本没被执行到'，而不是'这段代码可有可无'**。症状是断言通过、但日志里没有任何目标代码的痕迹。涉及延时时把常量推到足够大（+1h 而非 +30s），别让边界条件替你下结论。
- **"路径被走到"≠"动作被守住"**：报"已加测试守住"前**先把修复删掉跑一遍**；删了还绿就只算"路径记住了"，必须在测试注释里写明它守不住什么
- **「断言写错对象」比没写断言更危险**（2026-11-02，P0 服务化层连踩两次）：它给人"有守卫"的错觉，而实际什么都守不住。两次形态：① 想守「重载编号不随源码书写顺序漂移」，却写成"同一个 jar 扫两次要一致"——同一次扫描当然自洽，退化排序后**依然全绿**；改成"两份书写顺序不同的 class 输出要一致"仍绿，因为断言比的是**名字集合**（恒等），该比的是"`ping` 必须始终绑定无参、`ping_2` 必须始终绑定 `(int)`"。② 另一处冗余排序删掉后测试全绿，是因**真正的排序在上一层**（`ExtensionScanner` 已排过）——退化了一个不起作用的冗余件，当然没反应。
  → 判据：**退化之后仍全绿时，先问"我退化的是真正起作用的那一处吗、我断言的是不是会变的那个量"**。两条自查：(a) 把待验的保证用一句话说出来，问"这句话里哪个量真的会变"，断言必须落在那个量上；(b) 反注入后仍绿 ⇒ 要么退化点选错（有冗余层在兜着），要么断言换了个恒等的量——**两者都要先定位再改测试，别直接换更严格的断言碰运气**。另：反向注入前先 `grep` 确认那行代码真的被改了（本轮就有一次替换没生效、白跑一轮构建）。
**2026-11-09 新实例（机制更隐蔽）**：为验 `check_packaging` 有牙，我用 `str.replace('Multi-Release: true\n', '')` 篡改 jar 的 MANIFEST——**替换匹配空转**（实际是 `\r\n`），篡改静默失效，守卫如实报 PASS。我差点据这次 PASS 误判"守卫有漏洞"。改成**逐行过滤**（`splitlines(keepends=True)` + 保留不含目标串的行）后才拿到有效反向证据。
→ 判据：**注入/篡改后先验证"破坏真的发生了"**（再读一次文件确认目标内容已变），再拿它去验守卫。否则「守卫没报 FAIL」有两种完全相反的含义——守卫失效，或故障根本没造出来；不先区分就会误判方向。凡改 jar/zip/MANIFEST 这类**可能带 CRLF 的二进制容器**，别用整串 `str.replace`，用逐行/逐条目处理。
- **覆盖率缺口要按测试类单独复核**：全量汇总会把**已覆盖**行误报成缺口（`EmbeddedWarRunner` 骗过我一次）。真判据 = 全量未覆盖 **且** 该类单独跑也未覆盖。另一面：**不变量保证到不了的分支别硬凑测试**（凑出来是永绿死测试）
- **滑动窗口查重找重构点**：8 行窗口跨全源码，**先剥空行与注释行**（否则 import 块刷屏）；判据=同段逻辑逐字重复 ≥2 处且分处不同协议。**别误伤 codec 的 `encode` 骨架**（那是契约固有形态）
- **新增链路阶段要连带审下游**：加拦截功能时只改转发分支、漏了记录分支。判据=把所有读取该阶段产出的地方列一遍（**转发/记录/埋点/日志四类**）
- **文档声称 vs 实际配置的两个假阴性**：① `hermitix.<profile>.scriptThreads` 等六个通用键是基类按 `profileKey()` **拼接读的**，源码无字面量；② 端口**今多写在各自 `application-<mode>.yaml`**（http `11000` / mq `16161` / proxy `11100` / war `basePort: 18000` / metrics `19999` 均见 `port:`；tcp 端口由交易组 yaml 的 `port:` 决定；job 无端口）——「yaml 无 `port:`、取自 Starter 代码默认值」的旧说法**已不适用**（2026-11-10 核对 yaml）
- **「收敛成单一来源」要在五条分支上复核**：`MODES` 那次我在 main 收敛了三处清单，却在三个宿主通道各漏两处硬编码（usage + 报错文案），且全部停在五选一、缺 `proxyServer`——用户不带 `--mode` 启动只看到五种模式，会以为代理挡板在宿主上不可用（switch 里其实有）。修法是 `MODES` 改 **public**（宿主入口在 `com.bb_docs.hermitix.boot` 包，包内可见拿不到）+ 三处改派生。判据：宣称单一来源后用 `git grep` 在每条分支数一遍旧清单还剩几处；宿主入口在别的包，共享常量要 public 才能被派生。
- **netty 版本仲裁的实际状态（2026-11-01 已实测，别再疑）**：三条宿主通道的 netty **七个模块全部解析为 `4.1.115.Final`**（springboot 通道 `dependency:list` 实测，其余按 pom 结构核对）。 springboot **没有 netty-bom 导入**也安全——它在 dependencyManagement 里对 netty 六模块写了**显式 `${netty.version}` 直接依赖**，而**直接依赖版本优先于任何 BOM**（micronaut pom 注释里那句「真正生效的锁是直接依赖声明，只调 BOM 顺序并不够」说的就是这事）。 quarkus 靠 netty-bom **前置**（早于 quarkus-bom）；micronaut 靠 BOM 顺序 **+ 直接依赖双保险**。→ 判据：验证版本是否被混装，**看 `dependency:list` 的解析结果，不看 pom 里写了什么**；只用一条命令不用翻四个文件。
- **第二种文档失真：「代码支持」≠「用户能用」**：`idleSeconds` 在 `AbstractNettyServerBootstrap` 有形参、`IdleKillerTest` 也验证了"0=全关"，但**六个 Starter 全走 4 参构造、恒为 300**，用户没法改（已记为 L-5）。判据：声称可配置时**追到实际装配点**确认有人传非默认值。（同类 2026-11-04：lang-rust 的 `scriptThreads` 被 tokio worker 数静默封顶——配成 64 也只跑 ~20，`scriptThreads=64`+并发 256 时 **0 个 503** 就是证据；已改 `spawn_blocking` 修好。**判据：拿并发/负载去撞那个配置，看它到底生不生效。**）

## 自踩过的坑（比结论更有价值）

- **删 `scripts/` 下目录前先 `git status`**：那里有**被跟踪的样例交易源**（与同名 zip 并存，**zip 才是产物**）。我误 rmtree 过 `groupA/`/`groupB/`/`user/`，`git checkout --` 救回
- **读日志先搞清 appender 打去哪**：本项目 `logback.xml` 同时有 CONSOLE 与 FILE 两个 appender，而 `logs/service.log`（FILE）才是完整记录。2026-11-01 我探 HTTP 热加载时**只读了进程 stdout + 用 grep 匹配中文**，两条错叠在一起：① 该走文件的却被 stdout 截断观察；② CJK 经 git-bash GBK 代码页后 grep 中关键词永远不命中。于是我看到"无扫描、无'热加载已启动'"，**差点报成"热加载没跑"的重大缺陷**——实际日志第 31 行明写「热加载已启动 (间隔: 5s)」，且新丢的 zip 被正常扫到（hrz 返回 200）。
  → 判据：**探活/读日志别用 grep 匹配中文**；落盘成文件后用 Read 工具看，或用只含 ASCII 的稳定片段（行号、类名、`间隔:`）定位。这条与已记的「探针与 e2e 冲突时先信后者」是同一教训的不同切面：**探针本身会骗人**。
  **2026-11-09 新切面**：不只 grep——**用 Bash 的 `print` 看文件里的中文同样是假的**。我改 `check_new_protocol.py` 时用 `print(repr(line))` 瞄中文（GBK 终端 → 满屏 `\uXXXX`/问号），就断定"文件内容读不出来"，于是绕开 Edit、改用临时 Python 脚本做字符串手术，**连错三次、还留下一个语法损坏的文件**。真相是 **Read 工具读中文完全正常**（`read_file` 直接显示中文）。判据：**判断"文件能不能读"只能用 Read，不能用终端输出**；`repr()` 会把非 ASCII 转义掉、print 会被代码页毁掉，两者都是显示层假象，不是文件真容。
- **自造临时进程探活最不可信的是"没等就绪"**：连写 4 版脚本全因没等「端口在听 + 首扫完成」而得出一串**假 404**，差点报成缺陷。照抄 `e2e_smoke.py` 的 wait_port + wait_log，**别自己发明等待逻辑**；探针与既有测试/e2e 冲突时**先信后者**
- **改聚合判定时，先想清楚"三处输出"是否还一致**（2026-11-09 实测三次才改对）：给 `check_new_protocol` 的 6a 从「查 1 个文件」扩成「查 4 个（基线 + 三宿主）」，我逐次踩了三个坑——① 基准路径数错 `parent` 层级；② 让宿主也要求 `MODES = List.of(...)`（其实 MODES 是单一事实源、宿主复用基线的）；③ 最隐蔽的一处：6a 沿用 `ok_any`「任一满足即 PASS」的聚合语义，**破坏一个宿主的 case 后状态仍 PASS、明细报缺口、exit 1，三者自相矛盾**。
  → 判据：**判定从"任一"改成"全部"时，必须同步检查状态标记、明细列表、退出码这三处输出**——它们常由不同变量/表达式驱动，改一处不漂已是侥幸。反向注入要往"新的失败分支"上打（那次我是把 quarkus 的 `case "jobServer"` 改成 `jobServerX`，才让它无处可逃）。
  → 附带：`git_helper` 没有 `checkout` 子命令，还原要用 `run checkout -- <path>`。
- **含中文（尤其全角标点）的内容走 Write/Edit，别走 heredoc**：2026-11-01 我用 heredoc 写文档段，bash 的 GBK 代码页把**所有全角逗号与全角括号静默吞掉**（36 个逗号变 0、"就绪度（2026" 变 "就绪度2026"），而句子仍读得通、极难发现。从 `git show` 输出看出不对，`git checkout HEAD~1` 恢复后用工具重写。→ 与已记的「中文提交信息写文件别走 shell 传参」同源，但那条例只管 `commit -F`；**本条推广到任何含全角标点的长中文段落**。写完的自检：数 `chr(0xFF0C)`/`chr(0xFF08)` 是否为 0（为 0 即被吞）。
- **建分支给短名，求对象 ID 才给完整路径**：`git branch "refs/heads/lang/go"` 会建出一个**字面名叫 `refs/heads/lang/go` 的怪分支**（`for-each-ref` 显示 `refs/heads/refs/heads/lang/go`）——2026-11-01 我这么干过，建了三个怪分支才发现并删除重建。完整 ref 路径只该出现在 `rev-parse` / `update-ref` / `merge-base` 这类"求对象 ID"的命令里；`branch` / `checkout` / `push <refspec>` 按短名（`lang/go`）给。这条与已记的「动分支用完整路径」是**同一枚硬币的两面**，别只记一半。
- **tag 一致性比对**：`ls-remote` 返回的是**附注 tag 对象自身**的 sha，拿 `rev-list -n1`（= commit）去比会**全部误报 DIFF**。用 `rev-parse`
- **写完中文长段要 utf-8 strict 自检**：本会话两次把西欧字符手滑写进文件（`UpstreamClient.java` 注释里的乱码、`hermitix-verified-...md` 里的 `í亲切地`），都是自己回头读才发现。用 heredoc/字符串拼长中文段时 Escape 与标点最容易带进 `à-ÿ` 这类字符。→ 判据：写完 `raw.decode('utf-8')` 严格解一遍 + 数 `U+FFFD`（应 0）。注：**控制台显示乱码不是文件问题**（git-bash 代码页），要区分。
- **正则扫 `getMethod(` 会把普通 getter 误报成反射**——先看清是 `java.lang.reflect` 还是自写访问器

## 性能实测（本机口径）

- [Go 微基准噪声极大，别拿两个 bench 相减](lang-go-bench-noise.md) — 单次 `Execute` 在 77–160µs 跳；结论取多轮 min/median；要量机制就**直接微基准**（实测机制 ~0.94µs，非旧记的 ~100µs）；报优化前先做开/关 A/B（是 2026-11-04 否定「worker 池」、修正缓存收益的那轮）
- [测吞吐上限要用非 GIL 客户端](throughput-needs-non-gil-client.md) — Python 多线程会先在客户端侧饱和，把不同服务端压成同一个数；换 `load_test --client go`（`tools/loadclient`）后 Java ~221k vs lang-go（**去掉每请求 stat 后 ~207k = 94%，过 80% 门槛**）/lang-rust（**四步后 ~112k**，仍 ~51%）
- [控制变量法定位真大头（别照旧结论微调）](ab-control-to-find-real-bottleneck.md) — 2026-11-07 Rust 优化：照《09》旧结论做三轮瘦身全落进 ±15% 噪声；改用「单连接延迟分解 + 关掉某环节 A/B + 留一条上界探针」后，一项 spawn_blocking→自建池就 **+44%**，并推翻旧结论三处（大头不是 Lua 装配）。裸 axum 162k vs 完整链路 146k ⇒ 换 HTTP 栈最多 +11%，够不到 80% 门槛
- [同机压测会把「压测机极限」当成「服务端极限」](same-box-loadtest-ceiling.md) — 500ms 档停在 1024 TPS 就是压测机崩、不是平台顶（差 2.6 倍）；容器化（服务端 4C8G + 客户端留宿主）后同档 2662。裁判永远只认服务端 `/metrics` 计数；判据看 p50 是否还稳在「延时 + 微量开销」
- [Rust 已收口：51%→70%，差距判定不该追](ab-control-to-find-real-bottleneck.md) — 阻塞池（blocking.rs）+ 每请求分配瘦身；`--lang-threads 512` 下 c=128：Java 206k / Go 196k / **Rust 146k**。延时长起来三端即趋同（100ms 时 ~99%）。tcp/mq/job/proxy 本是原生线程，不受该优化影响
- [验运行时前先确认产物含改动](verify-artifact-contains-change.md) — 真进程验证「不生效」整轮白查，根因是 **fat jar 没重新打包**（class 里连新字段都没有）；先 `unzip -p` 做存在性检查再读日志。顺带：Maven resources:resources 只复制不删除 ⇒ 删资源/改 pom 后必须 clean 再 package
- [生命周期钩子要支持多消费者](multi-consumer-hooks-need-list.md) — 「组下线」只有一个槽时，新消费者要么顶掉旧的（指标僵尸序列）、要么不挂（闸表只增不减）⇒ 改 List + 逐个 recover；并加「两个消费者都被调到」的负向测试
- [性能瓶颈先 profile 再猜](profile-before-guessing-hot-path.md) — lang-go 我猜了几轮（锁/GC/机制）**全错**；一次 CPU profile 就定位到「**每请求一次 `os.Stat`**」（Windows 走 cgocall，占 71% CPU）；修后 **117k→207k**。判据：**吞吐问题先上 profiler**；**请求路径里别放 syscall**

## 离线做不了的能力（勿重复调研）

- [gRPC / h2c / HTTP3 三个离线封死的能力](offline-blocked-capabilities.md) — **依赖在位≠能用**（Netty HTTP/2 构造器包级私有；protoc 33.5 与 protobuf-java 3.25.1 API 不兼容⇒只走描述集）

## JDK 工具链（2026-11-15 升级）

- [JDK 21 + Netty 兼容上限 + 三个真踩过的坑](jdk21-toolchain-and-netty-ceiling.md) — **运行时 21 + release 21 字节码**（25 受 Netty 4.1.115 限制；**2026-11-18 已升 JDK25 + Netty 4.2.21，上限解除，见 ADR D6**）；包内 jre 必须与构建 JDK 同版本；shutdownGracefully 改静默期会炸出 55 个连锁失败

## 环境与工具（本机）

- [CC Switch ≠ DeepSeek Harness，别混](cc-switch-vs-deepseek-harness.md) — `127.0.0.1:15721` 上的本地代理是 **CC Switch**（`~/.claude/settings.json` 的 `ANTHROPIC_BASE_URL` 指向它）；`D:\SoftWare\DeepSeek Harness` 是**另一个**独立 Electron 应用。卸载某软件只动它自己的文件/注册项，别顺手改 settings.json

## 版本 / 分支 / 待决策

- **版本状态（2026-11-10 复核）**：**1.0.0 已发布**（2026-11-09，commit「release: 1.0.0」+ tag `v1.0.0`）——该发布把 main 历史**压平为单个 orphan 提交**（旧史经 `archive/main-pre-flatten-c41ea60f`、`archive/preview-multi-lang-full` 标签固定）。1.0.0 内容 = 代理拦截式转发 + 声明式交易 + pacing + 入口模式单一来源化 + 三引擎 `scanAll`→`rebuildIndexes()`（即原计划的「0.2.0」，发布时更名 1.0.0）。**本地现有 `main` 与 `preview/multi-lang` 两分支**（后者=三条语言实现完整快照），remote 仅 `gitee` 一个。**592 测试全绿 / e2e 冒烟 14-14**
- **版本决策已落（勿擅动版本号）**：原「是否发布 0.2.0」已由 **1.0.0（2026-11-09）** 取代，三处版本（`pom.xml`/`PlatformVersion.VALUE`/`application.yaml`，`VersionConsistencyTest` 钉住一致）现为 `1.0.0`。~~② origin 明文口令~~ **已消解（2026-11-09）**：`origin` 整个 remote 已从 `.git/config` 移除，现在只剩 `remote.gitee.*`；`probe origin` 报『不可达』只是脚本对不存在远程的兜底提示，**别据此以为还有 origin**——历史上有过按此误判、把远程改错方向的事
- **多语言方向：P0 已交付上线（2026-11-02）**。六册方案在 `docs/开发手册/设计方案/多语言重构/00~07`（新增 07 开工就绪度评估）。核心主张：**「jar→HTTP/JSON 零配置服务化」不是新造子系统**，而是复用现有「交易组 zip 加载模型」换第二种载荷（staging 解压 / 坏包就地失败 / SHA-256 变更检测 / 隔离 CL / ScriptExecutor / Metrics / RequestRecorder 全部复用）。**已落地**：`mock/extensions/` 六件（Scanner 7 + Loader 10 + ApiDescriptor 8 + Dispatcher 9 + Invoker 7 + HttpHandler 4 测试）+ `tools/dev/e2e_extensions.py` 真进程 8/8。**接入形态**：挂在 httpServer 上、`hermitix.httpServer.extensionsEnabled` **默认关**（环境变量 `HERMITIX_EXT_ENABLED`）——不开则管道与原先逐字节相同、一键回退。命令形态（独立 `--mode=extServer` vs 内嵌）**始终未拍板**，但那一层只是复用同一套 Loader/Handler，不影响已交付部分。
  另三条 lang/* 并行分支**均已实现 wire 契约解析且由 check_lang 真跑**：go（`go test ./...`）/ rust（`cargo test --offline`，17 测试）/ openresty（Docker 里的 LuaJIT，10 测试——本机没 Lua 工具链，但 `openresty/openresty:latest` 镜像本地有）。`python -m tools.dev.check_lang` 守契约腐烂，**改 wire 契约（02 册 §1）后必跑**。
- **「自己测自己」的夹具抓不到跨语言契约漂移**（2026-11-02 实测）：Go 侧 `check_lang` 一直全绿，但它的 `/__api` 解析模型与 Java 真实输出差了**一整层 services**——Go 只拿自己手编的夹具测自己，天然抓不到"与 Java 对不上"。修法：**夹具必须来自对方真实产出**（e2e 服务日志里的 discovery json 逐字抄来，固化进 `impl/go/internal/api/testdata/api-real.json`，配 `TestAgainstRealJavaDescriptor` 离线验）。**纪律**：跨语言契约的样本不能手编；手编样本会让双方各自绿、契约静静烂掉。另：该样本必须随契约更新，否则从"防漂移的锚"退化成"漂移的帮凶"。
- **并行分支的文档也会腐烂，且方向和 `framework/*` 相反**（2026-11-03）：`lang/*` 是从 main 切出去的并行分支，**不同步是对的**（各自演进）；但 main 上改的**共用文档**（CLAUDE.md / 设计方案 / CHANGELOG）它们不会跟着走——于是在 `lang/go` 上干活的人看不到 `check_lang --anchor`、`parity_check`、`tmp_clean`，也不知道"OpenResty 不是没工具链而是走 Docker"。
- **「保真度」测试的 shape 必须真能分叉，否则是摆设**（2026-11-03 实测）：`parity_check` 早版只测 string/double 两种，把 int/boolean/array/byte[]/void 五种留在夹具里当摆设——**而分歧高发区恰恰是它们**。补全七种后又發現：把 Go 侧整数入参从 `7` 改成 `7.0` 注入退化，**仍然全绿**——因为 Java 的 Jackson 会归一成 int，输入侧根本不分叉。
  **判据**：判别一个 shape 有没有判别力，问「**改动某一侧的行为，这个 shape 的输出会变吗**」；不变就是摆设。真正有判别力的是**输出侧**的表示差异——本例是「整数值的 double 该序列化成 1.0 还是 1」，它当场抓出 Go 客户端用 float64 解码把 `1.0` 改成 `1`（最小复现：`json.Unmarshal`+`Marshal` 得 "1"，`UseNumber` 得 "1.0"）。
  **同类纪律**：注入退化后仍全绿，先怀疑「我退化的点在这条断言的火力范围内吗」，而不是收工。
  **做法**：把那批文档整份 `git checkout main -- <files>` 搬过去。
  **为什么敢整份拷**（判据，别跳）：① lang 分支自己**没改过**这些文件（改动只在 go/rs/lua 源码与 tests/fixtures）；② main 侧的改动**全是"更正过期结论"**（尚未实施→P0 已交付、OpenResty 完全没有→Docker 可用、nginx 示例 `/api/`→`/ext/`），逐文件确认删除行无一是 lang 专属内容。两条都核验过才动手。
  **未根治**：这类漂移会反复发生。要根治得在 `check_lang` 里加一条"分支文档是否落后于 main"（类比 `--anchor` 对契约锚做的事）。暂时记账未做。
- **HTTP/1.1 客户端别用 read_to_string 读响应**（2026-11-03 实测）：服务端不带
  `Connection` 头时（HTTP/1.1 默认 keep-alive）**它不关连接**，`read_to_string`
  要读到 EOF 才返回 ⇒ 干等 read_timeout。症状极有特征：**整条链路只有一个前端不通**
  （curl/nginx/Go 都正常，唯独手写 TCP 的那个报 `os error 10060`）。
  修法：先找 `

` 解出 `Content-Length`，再 `read_exact` 精确读 body；
  没有该头（chunked/204）才退回读到 EOF。
  **排查两步法**（省掉盲目试错）：① 用 Python 重放客户端原样字节 → 通；② 用同语言写个
  最小探针读同样字节 → 也通。两步就把范围缩到"读策略"而非"请求格式"。
  附带坑：**cargo 增量构建会骗人**——文件改了但 `Finished in 0.00s`，跑的仍是旧二进制；
  `touch` 一下才生效。改 Rust 后看到"改动没效果"先怀疑这个。
- **比"一致性"前先确认四列同一口径**（同日）：把 nginx 的"原始响应文本"和 Go/Rust 的
  "解码后的值"放同一集合比，`len(uniq)==1` 恒 False——那不是前端的错，是比较口径不成立。
  改成两档：解码值一档、原始字节一档。**另一个同源疏漏**：脚本只收集 results 却没地方
  打印，exit=0 而什么都不输出，像"跑到一半死了"——加 MARK 埋点逐段定位才发现。
- **「base64 必须显式写」在 Go/Java 都不全对**（实测，两侧镜像）：入参侧 `[]byte` 由 `encoding/json`/Jackson **本就**按 base64 编，显式写是冗余（删掉测试仍绿）；**返回侧是必须**——JSON 已解成 any/string，不显式解回拿到的是 base64 串而非原始字节（删掉测试立即失败）。判据：**验"某段防护是否必要"时，分别退化两侧各跑一次**，别因一侧通过就断言整条必要（或整条冗余）。
- **Docker 里跑验证服务的三个坑**（2026-11-03 实测，OpenResty 配置验证时逐个踩）：1. **nginx 在容器里必须 `daemon off;`**——默认自我 daemon 化后主进程退出、容器立即停，症状是「起了个空容器、`docker logs` 什么都没有」，极易误判成配置错；2. **镜像里的 `luajit` 二进制没有 luasocket**，起不了独立服务进程——nginx 自己的 Lua 运行时才有 cosocket，假上游要做成**同一配置文件里的一个 server 块**；3. **Docker Desktop(WSL2) 下 `--network host` 的 127.0.0.1 指 WSL 内核**，容器访问不到 Windows 宿主机上监听的服务（镜像里 wget/curl 常也没有，别指望探活）——验证用的对端（假上游、依赖服务）尽量与主服务**同容器**，最接近真实部署形态。另：bind mount **只认 Windows 风格路径**（`D:`，斜杠会被 MSYS 改写，`MSYS2_ARG_CONV_EXCL=*` 可挡）；新加子目录偶尔不进快照——**先在宿主机 `find` 确认文件真存在**再怀疑 Docker。
- **origin（内网 gogs）已移除**（非仅不可达，2026-11-09）：`git config --get-regexp '^remote\.'` 现只剩 `remote.gitee.*`；`probe origin` 报『不可达』是对**不存在的 remote** 的兜底提示
- **宿主方向在 `framework/<宿主>/`（2026-11 起随整体「按实现分桶」并入 `impl/`）；四条 `framework/*` 分支已于 2026-11-07 删除（`archive/framework/*` 标签固定）**：宿主增量只有「一个入口类」，由 `pom.xml` 的 profile（`-P<宿主>`）叠加源码根 + 宿主依赖 + 覆盖 Main-Class。于是 `rebuild_channel`、「整份覆盖 pom 静默丢依赖」、`push-all` 的四通道 force-push **全部作废**（内容就在 main 里，随 main 演进）。构建：`python -m tools.build package -P <宿主>`；**quarkus 的 `quarkus:build` 必须绑 `prepare-package`**（早于 shade，否则 shade 先把 jar 换成 uber-jar、增量化撞出 smallrye「not a subtype」）。见 `framework/README.md`。

## 多协议扩展里程碑（2026-11-11 ~ 11-13，28 commits 已推 gitee）

- [多协议扩展：八模式齐备 + 693 测试全绿 + 通用坑清单](protocol-expansion-2026-11.md) — M04/M05/M06/M09/M01/M02/M07/M10/M08/M12/M03a-d/M11 全交付；**多端口启动模型（start() 阻塞到 closeFuture ⇒ 每端口一线程）**、协议层挡板命名契约 `{P}ServerHandler.java`、decoder/handler 字节契约用 A/B 隔离探针定位、手工 wire 字节测试（Kafka11/MQTT9 不引客户端库）及其代价（订阅解析未经真客户端验证，K-1）
