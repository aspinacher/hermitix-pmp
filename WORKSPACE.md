# hermitix-pmp 工作区清单

> 本仓库 = **工作区聚合层**：跨项目的文档（P2 台账 / 验收 / 集成协议 / 规范）+ 五个项目仓库的索引。
> 五个项目是**独立 git 仓库**，各自推各自远程（下表）；本仓库不重复存源码。

| 项目 | 远程 | 分支 | HEAD（2026-11-19） |
|---|---|---|---|
| hermitix-orbit | https://gitee.com/aspinacher/hermitix.git | dev/parallel-12-p1-unify | 85bf8ba2 |
| hermitix-mock | https://gitee.com/aspinacher/hermitsim.git | main | （见各自仓库） |
| hermitix-kit | （无远程——待建） | main | （本地 4 commits） |
| hermitix-seed | https://gitee.com/aspinacher/hermitgen.git | main | （见各自仓库） |
| hermitix-load | https://gitee.com/aspinacher/hermitron.git | java-impl | （见各自仓库） |

## 同步周期（2026-11-19 定）

1. **波次 checkpoint**：每波全量验证绿（测试 + deploy + 冒烟）后立即推对应项目仓库；
2. **每日兜底**：计划任务每天 22:30 遍历本仓库 + 五个项目仓库，各自推送未推送提交（禁 force、禁碰他仓 main、脏树只报告不代提交；kit 无远程则报告提醒）；
3. **里程碑**：各项目合并其主分支后由对应窗口打 tag 推送。

## 版本管理内容口径（2026-11-19 用户定）

- 只进**源码和文档**；构建产物 / 运行数据 / 大文件（>100MB）一律 .gitignore 前置排除；
- 各项目仓库的忽略规则见各自 `.gitignore`（如 orbit 的 `tools/bin/`、`target/`、`var/`）。
