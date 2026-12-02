# 源码反硬编码门禁化（第七批）

> 2026-12-02 · 基线起点 `09e30e2`（第六批）· 用户级「反硬编码」纪律从人工审计升级为机器门禁

## 1. 任务目标

第六批靠人工审计修掉了既有违例，但纪律本身没有机器护航——后续业务切片随时可能把硬编码带回来而无人知晓。本批交付 `tools/srclint/anti_hardcode.py`：端口／主机／URL 字面量若无行内豁免理由即阻断，并入既有 docs gate 作为第二步（**不新增 gate 类别**，维持「四类本地门禁／四 job」不变量与三件套口径不变，与 anchor_check 入门禁同构）。

## 2. 完成范围

| 文件 | 改动 |
|---|---|
| `tools/srclint/anti_hardcode.py` | 新增：静态门禁（Python 标准库，cwd 无关，判据实算零硬编码清单） |
| `scripts/verify-all.sh` | gate_docs 增第二步；头注同步 |
| `scripts/verify-all.ps1` | docs 命令链同步（BOM 复验保持） |
| `.github/workflows/ci.yml` | deliverables job 增「源码反硬编码校验」步 |
| `README.md` | 验证节增命令；BASE-04 描述改「文档＋源码反硬编码」 |
| `hermitix-web/vite.config.ts` | 6 处命中加行内豁免标记（1 前行＋5 同行） |
| `hermitix-orbit/.mvn/wrapper/maven-wrapper.properties` | distributionUrl 加单独占行标记（见 §5 教训） |
| `handoffs/BASE-04-证据流水线部分交付.md`、`BASE-04-PowerShell平行入口.md` | 头部追加「2026-12-02 续校订」块 |
| `handoffs/门禁序列变更文档时效性收尾.md` | 校订映射表补一行指向本批 |

## 3. 关键改动与决策

| 决策点 | 结论 | 理由 |
|---|---|---|
| 挂载方式 | docs gate 第二步，非第五 gate | 类别不变→三件套「四类本地门禁」不失真、BASE-04「四 job 逐条对齐」不变量不破、无需新 CI job 拓扑 |
| 豁免机制 | 行内标记 `hardcode-exempt: <理由>`（同行或紧邻上一行） | 标记与代码同行演进，不像行号豁免清单那样一编辑就漂移 |
| 理由校验 | ≥4 字符且禁占位词（n/a、tbd、- 等），空理由豁免本身判违规 | 防「标记了但等于没标记」 |
| XML 命名空间行 | 按模式排除（含 xmlns／xsi:／schemaLocation 的行） | schema 标识不是端点，无需标记 |
| 扫描范围 | hermitix-orbit（java/yml/xml 等）＋hermitix-web/src/ts + 根 *.config.ts＋scripts＋.github；不含 tools/、*.json、文档 | 判据载体自身不扫；json 无行内注释语法标记约定不可用（包元数据发版人工把关） |
| 端口模式 | `port/PORT` 关键字（前后非字母）隔 ≤5 非字母数字接 2-5 位数字 | 覆盖 `server.port=9090`、`-Dserver.port=8080`、`PORT || 5173`；`${VAR}`/`port=0` 不误报 |
| wrapper URL 豁免分类 | 工具链基础设施（与 dev-env 工具链解析同类、随 wrapper 基线锁定） | 门禁首跑即抓出此真违例，按「非业务接口」分类显式豁免 |

## 4. 验证方式及结果

- **正向**：`python tools/srclint/anti_hardcode.py` → PASS：扫描 25 文件；未标记命中 0；显式豁免 9 处均带理由；XML 命名空间/schema 排除 9 处。docs gate 双命令序列实跑 PASS；`bash -n` 通过；vite typecheck EXIT=0。
- **反例三连（阻断实测）**：URL 注入 Java → FAIL `[URL] http://10.0.0.1:9090/api`；端口注入 `test-setup.ts` → FAIL `[端口] port = 9090`；占位理由标记（`hardcode-exempt: n/a`）→ FAIL `[豁免] 理由为空或占位词`；逐一 `git checkout` 恢复后 PASS。
- **门禁自伤捕获（本批最有价值证据）**：wrapper 标记初版写在 distributionUrl 行尾，`.properties` 无行内注释语法导致标记被并入值 → 首轮 bash 全量证据 `run-20261202T023724Z` **backend gate FAIL**（`distributionUrl is not valid`）→ 改为单独占行后 wrapper 解析恢复（`./scripts/mvnw -v` 输出 Apache Maven 3.10.2 无错）。门禁体系反向抓住了自己造成的破坏，证伪了「自证」风险。
- **双入口全量证据**：bash `run-20261202T023919Z` 四门禁 PASS（docs 两步）；PowerShell `run-20261202T024002Z` 四门禁 PASS，exit 0（末行乱码＝已知捕获假象）。
- **check-env 复验**：RESULT PASS（verify-all.ps1 BOM 保持）。

## 5. 已知限制或风险

- **`.properties` 陷阱（已修复并写入工具 docstring）**：该格式唯一注释形式是整行 `#`；行尾标记会被解析器并入值。任何后续在 `.properties` 加标记必须单独占行置于值行上方，否则运行时才炸（本次由 backend gate 抓住）。
- 正则路径防意外回潮、不防故意绕过（字符串里伪造标记文本可过）——与零漂移指纹同定位。
- 端口模式只认 `port/PORT` 邻接数字；`new ServerSocket(9090)`、`Host("x", 8080)` 等形态不拦（最常见形态已覆盖，docstring 已述）。
- 扫描 25 文件为当前快照；未来新源码域（如桌面端）需扩 `SCANS` 常量。
- 豁免计数 9 处含 vite dev socket 与 wrapper 两类基础设施，均带具体理由；若后续审计口径收紧「连工具默认也不许」，需重议并调整标记。

## 6. 未完成事项

- 同前批不变：Q-07/Q-10/Q-13/Q-14 收敛待用户拍板（决策包已备）；BASE-02 八项外部依赖待甲方指派。

## 7. 后续接手所需上下文

- 判据载体＝`tools/srclint/anti_hardcode.py`，docstring 含完整口径（三类模式、标记规则、properties 例外、范围边界）；`SCANS` 是范围唯一真源，扩范围改常量，勿在入口复制逻辑。
- 新业务切片接入：跑 `python tools/srclint/anti_hardcode.py`，FAIL 时或改注入或加带理由标记；本地双入口/CI 三处已同步，无需另行接线。
- docs gate 现行命令＝`delivery_gate.py && anti_hardcode.py` 两条；四类门禁类别与 ci.yml 四 job 结构不变；现行口径权威＝README「验证」节＋三处入口脚本。
- 本批提交后基线见 `git log`；`.evidence/` git 忽略，双入口 run ID 见 §4。