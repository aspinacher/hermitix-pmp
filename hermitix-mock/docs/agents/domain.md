# Domain Docs

How the engineering skills should consume this repo's domain documentation when exploring the codebase.

## Before exploring, read these

- **`CONTEXT.md`** at the repo root —— 本项目的领域术语表（glossary），先读它以对齐词汇。
- **`docs/开发手册/adr/`**：read ADRs that touch the area you're about to work in.
  （2026-11-07 已建索引页，收录 D1~D4 四条多语言重构决策；推导正文在
  `docs/开发手册/设计方案/多语言重构/06-待决项利弊分析.md`。）

If any of these files don't exist, **proceed silently**. Don't flag their absence; don't suggest creating them upfront.
The `/domain-modeling` skill (reached via `/grill-with-docs` and `/improve-codebase-architecture`) creates them
lazily when terms or decisions actually get resolved.

## 本仓库的领域文档现状

- `CONTEXT.md`（根目录）只做**术语表**，不展开架构。
- 深度设计正文一律在 `docs/开发手册/设计方案/`（`平台公共/` 地基 + `挡板运行时/` 六协议，索引见 `docs/开发手册/设计方案/README.md`）。
  需要细节时读对应分册，不要把设计正文复制进 issue / CONTEXT.md。
- `docs/` 只放**设计正文与规范**，不放**过程记录**；用大模型的规范见 `docs/大模型使用规范.md`。
- 新增或修改行为时，同步更新 `docs/开发手册/设计方案/`，而非在别处另起文档。

## File structure

Single-context repo（本仓库为单模块 Maven 工程，即此形态）:

```
/
├── CONTEXT.md
├── docs/开发手册/          ← 三通道：设计方案（设计正文）+ testing + adr（决策索引，推导在 设计方案/多语言重构/06）
└── src/       ← src/main/java/com/bb_docs/hermitix/（Maven 工程根在 仓库根/）
```

（Multi-context 布局仅在有 monorepo 信号时使用，本仓库不适用。）

## Use the glossary's vocabulary

When your output names a domain concept (in an issue title, a refactor proposal, a hypothesis, a test name),
use the term as defined in `CONTEXT.md`. Don't drift to synonyms the glossary explicitly avoids.

如果需要的概念不在术语表中，这是一个信号：要么你在发明项目不使用的语言（请重新考虑），
要么确实存在空白（记下来，交给 `/domain-modeling` 处理）。

## Flag ADR conflicts

If your output contradicts an existing ADR, surface it explicitly rather than silently overriding:

> _Contradicts ADR-0007 (event-sourced orders), but worth reopening because…_
