# 项目记忆索引 · hermitix-seed

> 本项目记忆存放在 `.claude/memory/`（跟仓库走）。索引每行一条，勿把内容直接写进本文件。

- [交付物必须落盘到本地文件](deliverables-to-local-files.md) — 方案/设计/产出物先写文件，别只在对话里说
- [机械重构的隐藏引用](mechanical-refactor-hidden-references.md) — 改名/搬包后必查反射与资源清单里的硬编码类名
- [hermitix-seed 项目](hermitix-seed-project.md) — 定位、关键决策、2026-11-09 品牌/结构重构要点与踩坑记录；文档权威已改为根六册树（2026-11-27）
- [用户画像](user-profile.md) — 中文沟通、先设计后编码、兼顾业务人员微调
- [演练 rc=0 不算证据](walkthrough-exit-code-is-not-proof.md) — 退出码/manifest 正常≠产物对，必须逐环节对账；修缺陷别顺手多加
- [不友好的行为可能在守边界](unfriendly-behavior-may-guard-a-boundary.md) — 改既有行为前先读注释；边界别用被校验数据推导
- [注入后先确认生效](verify-injection-actually-applied.md) — 「改坏看测试红」必须先验证注入真的改了行为，我已两次被骗
- [编码测试要配齐输入与输出](testing-charset-end-to-end.md) — 只配 GBK 读没配 GBK 写，读回来像乱码其实是夹具漏项
- [没实拍过别写「根因」](dont-write-unverified-root-cause.md) — 未验证的归因写进文档会误导人；我猜错 sun.jnu.encoding 白跑一轮
- [自描述必须与行为一致](self-description-must-match-behavior.md) — params() 是表单唯一数据源，声明了不读=骗人、读了不声明=配不到且不报错
- [自造输入的失败先怀疑夹具](suspect-your-own-fixture-first.md) — 被骗四次；单个案例只能写成「观察到」，不许写成「规则」（我差点把假规则写进文档）
- [报缺陷前先自证观测为真](verify-console-and-byte-state-before-calling-a-bug.md) — 两次误报都是观测假象（控制台渲染、head -1 切掉关键行）；字符级问题按 codepoint 看
- [空转测试会藏住文档漂移](vacuous-test-hides-doc-drift.md) — 夹具让「插入顺序==断言顺序」时它什么也没证；顺序断言要用逆序夹具，先测事实再决定改代码还是改文档
- [文档里的数字要机械钉住](doc-numbers-drift-pin-them-mechanically.md) — 「N 项测试/M 条命令」每次改代码都漂，本轮三个数两个错；已用 DocsConsistencyTest + Go 侧计数断言钉住
- [包内自证 ≠ 防伪造](in-package-self-evidence-cannot-prove-provenance.md) — 包内清单和产物一样可改；完整性检查必须配一个包外值，且解包那侧要把它报出来
- [静默失败有两个方向](silent-failure-has-two-directions.md) — 「配了不生效」既有"声明了不读"也有"写了没人读"；每个写配置的入口都要问「这个键有谁读」
- [写入时机决定取值存不存在](write-timing-decides-whether-a-value-exists.md) — header 里用 count/sum 恒为 0 且不报错；先写的只能放常量，每个取值都要问它依赖的数据在此时机存在吗
- [已登记的缺口要当"新表现"处理](registered-gap-needs-new-symptom-treatment.md) — 别重开"发现它"也别越权实现；做够得着的那一半（提示）、只提示不改判定、写回原条目
- [误置清单加项要先证排他性](dispute-list-entries-need-exclusivity-proof.md) — 判据不是"实现在别处读了它"而是"它在别处有没有合法含义"；min/max 即是反例
- [测试迁就环境≠被审视过](test-encoding-platform-default-is-not-review.md) — 见到 System.lineSeparator() 之类的断言要停一下：有人撞见过并绕开，不等于合理；顺它查可能查出文档承诺了不存在的能力
- [值可复现≠产物可复现](value-reproducible-is-not-artifact-reproducible.md) — 纯函数性只守行数据；落盘层有自己的随机源（PDFBox 随机 /ID）。判定要跑两次比 sha256，定位先 mask-and-diff
- [空比对不是通过的检查](an-empty-comparison-is-not-a-passed-check.md) — 0 个文件比 0 个文件 →"一致"把"没比"说成"比过了"；任何一致性结论都要能答"比了什么、多少"
- [报错里的建议必须真能成](error-suggestions-must-actually-work.md) — "请用 X"是会被执行的指令；它说"用 SimSun"而 SimSun 正是失败的那个。跨平台建议要落到具体文件名
- [修一处必须整类重扫](fix-one-instance-of-a-class-then-resweep-the-class.md) — 最初撞见处几乎永远不是全部；停在第一处=把谎话说得半真半假，那比全假更难被发现
- [不是每类检查都该自动化](not-every-check-should-be-automated.md) — 先测假警报率：>20% 就改人工流程。判据是"两边是否都是可枚举真值"；文档示例块的失败 69% 是合法片段
- [登记表要当索引用](use-a-registration-table-as-index-not-conclusion.md) — 清单晚于教学存在，表格本身不会让别处闭嘴；反向 grep"谁还在教"能翻出最差情形（语法错掩盖后面六个问题）
- [静默失败有三个门](silent-failure-has-three-doors-not-two.md) — 我把「配了不生效」记成两个方向，漏了最普通的第三个：脚本字段层从没设防（§45 才修）
- [接热路径会炸出潜伏缺陷](wiring-a-check-to-a-hot-path-exposes-latent-crashes.md) — {seq:N} 的冒号让 Path.of 抛裸异常，`check` 两年没人撞见；别对未渲染模板串构造 Path
- [测试里提过≠分支走过](mentioned-in-tests-is-not-exercised.md) — 24 个错误码全被"提及"，逐个触发时才发现一个夹具是空转的（`rows -5` 被 Groovy 解析成命令链）
- [半实现比没实现更糟](half-implemented-feature-is-worse-than-missing.md) — mark 模式存在但不打标：不报错、看着在工作，用户按"打标"做设计却得到看不出异常的数据
- [提示要落在用户会回的介质上](warnings-must-land-in-the-artifact-users-return-to.md) — stdout 给当场看屏幕的人，`-o` 写出的文件给过几天回来的人；落盘点在谁手里，计算点就得在它之前
- [问事实落在哪而不是有没有提示](ask-where-a-fact-lives-not-whether-theres-a-warning.md) — 找"提示不够明显"往往没货；列一遍事后会被问的事实，对照持久载体，缺口自己显出来
- [单测绿的机制可能零流量](a-mechanism-with-green-tests-can-have-no-traffic.md) — 熔断单测全绿但永远触达不到（fail-fast + 每次重建抵消了）；宣称前先问"用户走几步才触达"
- [先隔离后根因：vendor 崩溃防治手册](crash-containment-first-then-root-cause.md) — host 崩先修隔离再谈根因；改 vendor 归档前查熔断/锚点/作用域；staged 换档带回滚；GUI 进程退出码不可信
