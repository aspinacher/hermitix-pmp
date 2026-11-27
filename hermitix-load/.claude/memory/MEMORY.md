# 项目记忆索引

> hermitix-load 项目记忆。规则：语义分主题、不堆时间线；每条 ≤150 字符的单行指针。

- [**2026-11-12 会话状态**](project-state-2026-11-12.md) — 桌面应用与工具链 Go 化全落地、绿色版 DLL 闭包、待用户布局复审;下次接手先看这里
- [**2026-11-10 收尾状态**](project-state-2026-11-10.md) — 三层验证全绿、linux 首次真跑、唯一未做项是 linux 插件；下次接手先看这里
- [**java-impl 分支立项**](project-java-impl-branch.md) — Go 主线在 `main` 不动；阶段 1 协程闸门已过，下一步最小闭环
- [项目定位与 LoadRunner 映射](project-定位.md) — 压测引擎，脚本三段式 init/action/end + 事务/集合点/参数化/思考时间
- [构建环境](project-构建环境.md) — bash 的 PATH 里没有 go；构建/测试走 tools/build 的 Go 工具(.cmd 入口)
- [GTK4 原生壳的构建决定](gotk4-native-shell-decisions.md) — 显式 gtk 标签不用 cgo；glib 主循环跨线程 quit 安全；gotk4 命名怪癖
- ["真桌面应用"=原生控件](native-app-means-native-widgets.md) — 不是原生壳+浏览器；被推翻的文档结论要回头改写
- [.cmd 批处理必须纯 ASCII](batch-cmd-ascii-only.md) — cmd 按 ANSI 代码页解析，UTF-8 中文注释会被字节流拆断
- [文档示例必须有测试守卫](doc-examples-need-tests.md) — 示例不随代码测会静默烂掉，本会话栽过四次；含 CRLF 与 Write 覆盖两个坑
- [验证要针对行为不是返回值](verify-behavior-not-return-values.md) — 只改返回值能过的断言没对准性质；副作用型行为要能观测副作用本身
- [依赖代价 vs 能力](dependency-cost-vs-capability.md) — 引入库前先撞"项目既定目标"；go-plugin 技术全 PASS 但因涨 43 module 被弃
- [go mod vendor 会剪子集](go-mod-vendor-prunes-subsets.md) — "能力在依赖树里"≠"在 vendor 里"；判断零依赖可行性必须看 vendor 不是模块缓存
- [Win32 主线程消息循环](win32-main-thread-message-loop.md) — 窗口/托盘必须主线程跑循环，否则"图标在但点不动"而测试全绿
- [查泄漏要计数不要猜](diagnose-leaks-by-counting-not-reading.md) — 读代码猜泄漏点猜错过一轮；判据取 N 轮差值，且测试用同名驱动会被判重而空跑
- [先分清 sink 是 push 还是 pull](push-vs-pull-sinks.md) — 本研究 prometheus 是 Pushgateway pusher 无 /metrics；我把判据写错却以为代码坏了
- [别报你想找的那个 bug](dont-report-bug-you-wanted-to-find.md) — "SLA 退出码接线反了"其实是我场景选错；先跑应通过的基线再下结论
- [先确认那个对象还在](verify-the-object-still-exists.md) — 「待验证」清单会积累历史包袱（UserSlot 已不存在）；判据取比例不取绝对值
- [0.0% 覆盖的包要当有 bug 看待](zero-coverage-packages-hide-real-bugs.md) — ConnReuse 按 max 合并的错就是这么找到的；优先测边界不测存取器
- [说清新守卫测不出什么](say-what-the-test-cannot-detect.md) — 蓄水池那行的统计检验其实测不出差异（撤掉仍绿）；判代码错前先穷举输入量级
- [default 分支会吞掉结构](default-branches-swallow-shape.md) — Lua 嵌套表转成 "table: 0x..." 让报文整段静默丢失；递归要防环、断言写"不该出现 X"
- [文档要对实际行为](audit-docs-against-actual-behavior.md) — 一天查出五处腐烂；用 grep flags[...] 做零成本 flag 审计，示例要真跑且判据分档
- [静默走错通道比报错更险](silent-wrong-channel-not-error.md) — TDM 示例名字对不上就 quietly 用本地 .dat，报表全绿但一天没连过；判据看对端收到什么
- [跨语言先锁字节级一致](cross-language-byte-parity-before-metric-parity.md) — 一条  就让整份 diff 全红而指标没变；换行别用 lineSeparator
- [搬实现前先读原侧源码](read-the-source-side-before-porting.md) — 关联分隔符是 => 不是 :、检查点失败计入错误率——两处都是我先写错的
- [Java 的 do 是保留字](java-do-is-a-reserved-word.md) — Go 的 Do 照搬会编译失败，报错"需要<标识符>"完全指不到真因；用最小复现文件 bisect
- [守卫要做证伪检查](vacuous-assertions-need-a-falsification-check.md) — 判据写成"与我的实现一致"就区分不了两个实现；撤掉修复看它是否变红
- [跨语言比对要喂逐位相同的输入](cross-language-parity-needs-identical-inputs.md) — 连随机源都要一样；我用 java Random 而 Go 用自写 LCG，差 16% 以为实现有偏
- [gitignore 行尾注释是字面量](gitignore-inline-comments-are-literals.md) — `/bin/  说明` 永远匹配不上且不报错；写完用 check-ignore -v 验
- [配并发前先量目标容量](measure-target-capacity-before-configuring-load.md) — mock 吞吐峰值在并发 4、16 反而崩；只测单并发会得出相反结论
- [整条链全通唯独没水龙头](whole-pipe-wired-except-the-tap.md) — 最深的"建了没接"：消费方齐全、生产方零命中；要反着 grep 写数的那一行
- [编译失败会伪装成测试通过](build-failure-can-masquerade-as-test-pass.md) — 探针删函数体致 build failed，`grep -c FAIL` 得 0；负向验证前先确认输出里有 `--- FAIL:`
- [时好时坏多半是目标被压垮](flaky-test-means-target-saturated.md) — 我把 50 用户压单线程 mock 归因成"未预热"；先做容量算术再谈不确定性
- [不可能的百分比=公式错](impossible-percentage-means-wrong-formula.md) — 200% 错误率是分子数了错误条目而非失败迭代；它污染 SLA 与三个 sink，且只在全失败场景显形
- [平台腐烂有两种形态](platform-tag-gap-hides-in-two-ways.md) — 缺 tag 让另一平台编不过（cross 只编生产代码所以抓不到）；合约零执行覆盖，且要如实说"编译过≠跑过"
- [project-refactor-2026-11.md](project-refactor-2026-11.md) — 架构换代:Java 引擎+Rust 代理/桌面,分期 A-F 全落地
- [**文档权威（2026-11-27 治理）**] — 唯一 authority＝仓库根 `../docs/` 六册树（`压测-` 前缀件）；原位 `docs/`（01-架构总览～24-项目重命名指南）已归档只读于 `../_doc-archive-2026-11-25/hermitix-load-docs/`，禁引为规格。本目录历史件中 `docs/NN` 指针均指归档件，仅作溯源
