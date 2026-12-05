# 工程模块与技术基线核查（零 drift 留痕）

- 日期：2026-12-03
- 类型：核查留痕（无修正；发现项均为既有合规事实）

## 1. 任务目标

承接「工程模块 README 通读」批的未竟面，对 hermitix-orbit（Java 后端）与 hermitix-web（React 前端）做技术基线与文档口径对读：NFR-01 技术基线、解法 §3.3 模块划分、实施计划 BASE-03 验收口径逐项比对工程事实。

## 2. 完成范围

- hermitix-orbit：pom.xml／两 Maven 模块的 Java 源码与测试／application.yml；
- hermitix-web：package.json 依赖版本；
- 对照源：`docs/01_需求文档/需求文档-v1.md` NFR-01、`docs/02_方案文档/解决方案-v1.md` §3.3 与 D1、`docs/02_方案文档/实施计划-v1.md` §BASE-03 行与任务表。

## 3. 关键改动与决策

无修正。核查结论六项，全部合规：

1. **Java 版本**：pom `java.version=25`＋`maven.compiler.release=25`＋enforcer `requireJavaVersion [25,26)`——与 NFR-01「Java 25」一致；enforcer 失败即构建失败（缺配置显式失败，反硬编码精神内化为构建门槛）。
2. **依赖锁**：`hermitix-orbit/lockfile.json` 在仓（maven-lockfile 插件，版本经属性外置）——满足 NFR-01「版本锁定文件在仓」与 BASE-03 验收「干净环境构建通过」。
3. **源码构成与反硬编码**：3 个主源码类——`WorkspaceTemp`（强制 `HERMITIX_TMP_DIR` 边界：缺失/空白显式抛 IllegalStateException、探测可写、java.io.tmpdir 校验须在根内）＋`HermitixApplication`（启动前调用 configureFromEnvironment）＋`WorkspaceTempHealthIndicator`（health 组件 `workspaceTemp`，失败返回 DOWN）。`application.yml` 端口 `server.port: ${HERMITIX_PORT}` 无兜底默认。anti_hardcode 机检覆盖 hermitix-orbit 的 java/yml/xml（全量 PASS 佐证）。
4. **测试非假绿**：`WorkspaceTempTest` 4 用例（缺失环境变量、空白值、边界内通过、越界拒绝）＋`HermitixApplicationTest` MockMvc 断 `/actuator/health` 的 `$.components.workspaceTemp.status=UP`——负向用例真实断言异常，非空跑。
5. **前端基线**：react 19.3.1／antd 6.7.2／typescript 7.0.2／vite 8.4.0，版本锁定文件在仓——与 NFR-01「React 19、antd 6、TypeScript 与单 SPA」一致。
6. **模块划分演进**：当前 Maven 两模块（hermitix-core 平台基建／hermitix-app 应用壳）与解法「平台底座」组对应；解法 §3.3 的 M01–M28 模块组尚未落为 Maven 子模块属 MVP 骨架期预期（切片任务未启动，实施计划无对应完成声明）——非 drift。

另核：BASE-03 行（实施计划 §2）对 `BASE-03-工程骨架.md` 的引用有效（D1 docs 层机检涵盖）；README 82 行「骨架、健康检查、依赖锁、前端静态交互」四类验证覆盖与工程事实相符。

## 4. 验证方式及结果

- 全量 `bash scripts/verify-all.sh`（本批唯一改动为交接文档，随批末轮复跑）：四类 gate PASS＋零漂移（见提交记录 run ID）。
- anti_hardcode 对 hermitix-orbit/heermitix-web 侧无违规（随 docs 步全量 PASS）。
- dgate D1／numbering／index 三机检随批 PASS。

## 5. 已知限制或风险

- 解法 §3.3 模块组→Maven 子模块的落地路径无文档承载（何时按 M 域拆子模块属切片期决策），当前两模块到期的拆分时点未在任何文档登记；风险＝后续切片若各自在 core/app 内平铺建包，与 §3.3 依赖方向规则（依赖单向、公共模块不反依赖）可能冲突而无机检可发现。建议在首个数据切片（CORE-01）启动前补一条包结构约定。
- TypeScript 7.0.2 版本显著高于常见稳定线，NFR-01 未钉 TS 小版本，不构成 drift；但若 TS 7 生态插件兼容性出问题，调整属工程基线批事项。

## 6. 未完成事项

- 包结构约定（解法 §3.3 依赖方向→Maven 子模块/包路径的可执行规则）待首个切片启动前补；本批只登记风险，不新增规则（无需求批次触发）。
- 其余 BASE 任务（BASE-02 外部依赖）状态不变。

## 7. 后续接手所需上下文

- 工程侧现状速查：后端＝2 Maven 模块/3 主源码类/2 测试类/health 含 workspaceTemp 组件；前端＝React 19＋antd 6 单 SPA；依赖锁双在仓。
- 反硬编码机检范围（tools/srclint/anti_hardcode.py 第 28 行注释与第 61 行清单）覆盖 hermitix-orbit 的 java/yml/yaml/properties/xml（排除 target）。
- 本批无代码与配置改动，git 变更仅交接文档与索引。