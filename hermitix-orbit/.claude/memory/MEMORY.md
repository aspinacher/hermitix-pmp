# 项目记忆索引

> **2026-11-23 清理**：完全重构方案启动，7 条旧设计绑定条目（插件机制/挡板方向/性能对齐/节点身份桥/前端组装/测试阶段/分支积压）移出至 [13_历史归档/23_重构前项目记忆存档](../../docs/13_历史归档/23_重构前项目记忆存档.md)；普适工程教训保留。新增 4 条本会话教训（见「工作规矩」与「验证」）。

> 一行一条，按「查什么」分四类。**新增记忆先看有没有同族条目，有就并进去，别另开一篇**；
> 每条必须带 Why 与 How to apply（CLAUDE.md 第 22b 条）。

## 环境与构建（怎么跑起来）

- [构建/运行环境](hermitix-orbit-build-env.md) — JDK·Maven·Go 未配 PATH；单 Vite 工程；测试跑 SQLite（无 Testcontainers）、权威验证打容器；无 Spring Boot / 全 Java / Jackson 3 / Jetty
- [数据/存储](hermitix-orbit-data-stack.md) — SQLite·MySQL 双方言；重构期改 DDL 需重建库；FileStore local·rustfs；CacheStore 进程内·Redis
- [两层角色与权限作用域](hermitix-orbit-two-layer-roles.md) — 系统角色管平台 / 项目角色管项目，有效权限＝并集；权限点 scope PLATFORM/PROJECT
- [配置三套分发机制](hermitix-orbit-config-three-mechanisms.md) — storage/cache 冷加载 · smtp/perf.sink 按需直读；敏感键写错**不启动失败、只首次使用时炸**（S-170 根因）；已有 env: 指针范式
- [禁止容器内构建/构建提速](no-container-build-fast-build.md) — 构建一律宿主（S-190）；package/deploy 带 -DskipTests；等待轮询、禁长 sleep
- [输出落点与后台执行](hermitix-orbit-output-location-and-background.md) — 一切输出只落项目内（禁 C 盘/%TEMP%——两次被抓+17GB 事故）；草稿/fixture 落 target/、方案进 docs/；长任务 hermitix-orbit-tool bg、禁 sleep（S-237③ 并族）
- [Go 版辅助工具](hermitix-orbit-go-assistant-tool.md) — tools/hermitix-orbit-tool/；任务覆盖与高频踩坑
- [推送报 413](hermitix-orbit-push-413-large-binaries.md) — **已解除**（2026-11-11 第三方包移出入库）；保留根因与排查法
- [镜像经国内源拉取](hermitix-orbit-docker-images-mirror.md) — Docker Hub 直连不通、Desktop 重置清空镜像；deploy 自动经镜像源补拉+重打 tag；绝对路径调 docker 要先把 Docker bin 加进 PATH（凭据助手）

## 验证（怎么证明改对了）

- [认清「跑着的那一份」](hermitix-orbit-verify-deployed-artifact.md) — 后端看容器里那份 jar、前端看 jar 里那份 assets、DDL 加列老库不补；附「首页挂掉」四步实测
- [前端验真三必跑](hermitix-orbit-frontend-verification.md) — typecheck 必跑 + e2e 按实际文案 + 列表接口形状不统一；附 IME key=undefined
- [前端资产陈旧坑](hermitix-orbit-static-asset-staleness.md) — deploy/package 已自动跑前端构建；手工 mvn package 仍不跑
- [列表接口形状不统一](hermitix-orbit-list-endpoint-shape.md) — {list,total} vs 裸数组；行内字段名取决于 SQL 别名（无全局 camelCase）
- [SQL 的坑（合一）](hermitix-orbit-sql-pitfalls.md) — MySQL 可移植性（1093/保留字/||）+ 目录四坑（撞名覆盖/占位符/归属进 WHERE/死 key 全仓核）+ MySQL SET 求值顺序
- [Vditor 必须自托管](hermitix-orbit-vditor-offline-assets.md) — 默认拉 unpkg → 内网挂起；已自托管 + 零外链 e2e 护栏
- [TID 由后端生成](hermitix-orbit-traceid-backend.md) — traceId 后端权威生成；失败请求必须记日志，否则「复制 TID → 检索」闭环是断的

## 工作规矩（怎么做事）

- [自主行事四条](autonomy-when-to-decide.md) — 明显差距自己拍、别用选择题问做哪项、「继续」只做最小相关一步、重设计阶段增删菜单无需确认
- [工作规矩四条](working-honesty-and-hygiene.md) — 报进度说真话不装绿；落盘铁律（可验证单元立即 commit + rm 前 git status）；改动卫生；评审只报不改
- [重构一步到位](refactor-one-shot-no-intermediate.md) — 不留兼容中间态、不留旧列；明知有副作用也直接改，不把副作用推给用户决策
- [别用 heredoc 改文件](no-backticks-in-heredoc-commands.md) — 反引号被 shell 吃掉、GBK 弄花中文；一律用 Write 工具
- [归档铁律：先删后插](registry-archival-remove-then-insert.md) — 待办簿归档必须先从队列删行、再插「已交付」；按锚点插会写回原地
- [派 subagent 的交代方式](subagent-briefing.md) — 像对刚进门的同事：目标+为什么、已探明/已排除、不外包思考
- [不硬编码铁律](hermitix-orbit-no-hardcode.md) — sys_config/plugin.json/SQL 外置优先；兜底须可被数据压制+配自检；常量一处定义
- [界面优先用选型库](library-first-antdx-echarts.md) — antd/antd-x、echarts、dnd-kit、monaco；先看现有页面结构再谈更好的 UI

## 阶段与方向（现在处于什么阶段、产品边界）

- [补测集中改集中跑](batch-tests-then-one-run.md) — 批 4–6 类 → test-compile 挡编译错 → 才跑一次 mvn test
- [文档布局](hermitix-orbit-docs-layout.md) — 唯一 authority＝工作区根 docs/ 六册树；原位 docs/ 已清空、旧体系归档只读（2026-11-27 治理）
- [plugin-sql-comment-prefix](plugin-sql-comment-prefix.md)——插件 SQL 注释行必须带 -- 前缀（裸等号行 MySQL 炸 schema 初始化；S-109 实测）

## 2026-11-23 新增（本会话教训）

- [useSyncExternalStore 快照必须缓存](s320-snapshot-cache.md) — getSnapshot 每次新对象 ⇒ React #185 无限重绘（凡渲染订阅组件的页面整页进错误边界）；快照只在 emit 时重建
- [模块新增必须登记 backend pom add-source](module-pom-add-source.md) — 漏登记 ⇒ 模块类不在后端测试 classpath，ContractDrivenApiTests 处理器实例化失败、路由 404（lifecycle 实测）
- [SQL 键必须登记目录](sql-key-catalog-registration.md) — handler 引用的 key 目录缺席 ⇒ 一调即 500 且启动期不报（S-315/S-319 同型两犯）；新设计须加启动期对账 gate
