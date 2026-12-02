# 交接文档：ci.yml 原型 job 补零漂移步骤（对齐本地双入口）

> 日期：2026-12-02｜任务：BASE-04（续批，任务 #38）｜分支：`rewrite/from-scratch`｜起始基线：`41ddc4d`
> 性质：工程流程交付；修正 BASE-04「本地流水线与四 job 逐条对齐」声明中的既有漂移
>
> **2026-12-02 校订**：本批建立的「四 job 与本地双入口逐条一致」不变量此后仍成立——当日 prototype gate 增至 **build→validate→verify_output→anchor_check→zero_drift 五步**时，ci.yml 与本地双入口三处同步修改；本文所述原型 job 两步→三步为历史记录，现行五步以上述三处现行文件为准。

## 1. 任务目标

`.github/workflows/ci.yml` 的 prototype job 原只有 `build.py`＋`verify_output.py` 两步，而本地双入口流水线的 prototype gate 已含零漂移复核（共享脚本 `product/prototypes/tools/zero_drift.py`）。BASE-04 交接文档中「命令逐条对齐」的声明在原型 job 上并不成立（既有遗留漂移）。本批对齐四类 job 与本地双入口的命令集。

## 2. 完成范围

- `.github/workflows/ci.yml` prototype job 增加「零漂移指纹复核」步骤：`python tools/zero_drift.py`（该 job 的 `working-directory` 为 `product/prototypes`，与既有步骤路径风格一致）。
- `product/prototypes/tools/zero_drift.py` 加固为 cwd 无关：原实现以 `os.getcwd()` 定仓库根、内部按仓库根相对路径调 build.py，在 CI 的 `product/prototypes` 工作目录下会双前缀失败；现改为从 `__file__` 向上结构锚定（查找含 `product/prototypes/tools/build.py` 的目录），三种调用场景（仓库根／CI 工作目录／任意目录）均实测通过。

## 3. 关键改动与决策

1. **对齐而非删减**：零漂移复核在 CI 同样有价值（验证原型构建确定性），且本地双入口已含此步骤——补进 CI 是消除漂移的正确方向，不是从本地移除。
2. **脚本加固顺带修正一个隐藏缺陷**：原 zero_drift.py 只能在仓库根执行，若照原样直接挂进 CI job 必失败；改为结构锚定后对既有调用方（本地双入口从仓库根调用）零影响。
3. **不改动其余三 job**：docs/frontend/backend 三 job 命令与本地流水线一致（backend 的 `-Dmaven.repo.local` 为 CI 隔离所需的环境差异，属平台必要而非命令漂移）。
4. **YAML 校验**：本机无 pyyaml，采用结构复核（缩进与相邻步骤逐字符一致、无制表符、全文通读）＋功能等价验证；改动为既有 list 内追加同构两步，风险受控。

## 4. 验证方式及结果

| 验证 | 命令／操作 | 结果 |
|---|---|---|
| YAML 结构 | 通读变更区＋制表符检查 | 缩进与相邻步骤一致，无 tab |
| zero_drift 三场景 | 仓库根／`product/prototypes`／仓库根复跑 | 均「125 文件，NONE（一致）」，退出码 0 |
| 流水线回归（bash 入口） | `bash scripts/verify-all.sh` | 四 gate PASS，证据 `run-20261201T200549Z`，零漂移 125 文件 |
| 对齐核对 | ci.yml 四 job 命令 vs verify-all.sh/.ps1 | docs／prototype（build＋verify＋zero_drift）／frontend（npm ci＋verify）／backend（mvnw clean verify）逐条一致 |

## 5. 已知限制或风险

- 当前 `origin` 为 Gitee，GitHub Actions 不触发——ci.yml 的对齐是「声明即事实」的事后统一，真正运行仍待 Q-12 平台裁定后将同一命令集搬入所选平台流水线。
- 本机缺 pyyaml，YAML 未经解析器校验（结构复核替代）；若后续引入 pyyaml 或 actionlint，可补一次机检。

## 6. 未完成事项

- BASE-04 完整验收：MySQL 真库门禁、契约测试流水线、CI 平台接入（Q-12）、浏览器端到端证据——均待 BASE-02。
- 业务侧：BASE-02 外部依赖 8 项申请单落实（`handoffs/BASE-02-外部依赖申请清单.md`）。

## 7. 后续接手所需上下文

- 零漂移单一实现＝`product/prototypes/tools/zero_drift.py`（本地 bash/PS 入口与 ci.yml 三处共用）；改口径只改一处。
- 该脚本 cwd 无关，任何路径调用均可；勿回退成 cwd 依赖实现。
- CI 平台裁定（Q-12）后：以 ci.yml 四 job 命令集为权威，搬入所选平台；本地双入口保持逐条对齐。