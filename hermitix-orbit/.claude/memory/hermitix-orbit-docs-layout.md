---
name: hermitix-orbit-docs-layout
description: hermitix-orbit 文档布局（2026-11-27 治理后）：唯一 authority＝工作区根 docs/ 单一六册树；原位 docs/ 已清空、旧体系归档只读；项目层只剩 README/CLAUDE/.claude-memory 三件套
metadata:
  node_type: memory
  type: project
---

hermitix-orbit 文档布局（**以仓库根 `CLAUDE.md` 第 22 条为准**，这里只作导航速记）：

- **唯一规格 authority ＝ 工作区根 `../docs/` 单一六册树**：`00_索引导读`｜`01_产品定位`｜`02_架构规制`｜
  `03_领域设计`｜`04_过程协作`｜`05_运行运维`，总入口 `../docs/README.md`；四卫星件以能力短名前缀
  （压测-/挡板-/造数-/工具箱-）平入各册，**不再按项目名分目录**。
- **本项目原位 `docs/` 已清空（2026-11-25~27）**：旧文档体系（原 01_平台概览～12_文档模板 十二册、
  `00_索引.md` 入口页、09_决策记录、10_项目过程待办登记簿、doc_lint）整体归档只读于
  `../_doc-archive-2026-11-25/`，**禁引为规格**；本文件旧版描述的旧布局已作废，以此版为准。
- **项目层三件套**：根级 `README.md`（身份/栈/构建/指针）· `CLAUDE.md`（会话自动加载的项目规矩）·
  `.claude/memory/`（工程教训，一条一文件）。规格内容一律落根树，项目内不另立规格文档。
- **防脱节机制**：`../docs/00_索引导读/文档治理规则-v1.md`（单一 authority、指针化、数字机械钉住、
  归档纪律、漂移检查）；门禁脚本已入仓为 `../tools/doclint/dgate.py`（仓根执行 `python tools/doclint/dgate.py`；早期工作件 `.task-memory/dgate-r17.py` 仅为溯源副本，已被入仓版取代）。
- 旧笔记里若见 `docs/08_功能设计`、`docs/开发手册`、`docs/23-*.md`、`00_索引.md`、`doc_lint` 等路径，
  一律按「已归档」处理，检索走 `../_doc-archive-2026-11-25/`。

关联：[[autonomy-when-to-decide]]、[[hermitix-orbit-build-env]]、[[hermitix-orbit-config-three-mechanisms]]。