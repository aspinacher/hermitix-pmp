---
name: backlog-phase-unit-test-first
description: 当前阶段＝清积压：以单元测试为主快速推进各功能点，先不做整栈发布验证；功能点全做完再统一发布测
metadata: 
  node_type: memory
  type: project
  originSessionId: 7516f820-5102-4ea7-9bed-650dad21f1c2
  modified: 2026-11-03T18:42:36.165Z
---

**当前工作阶段（用户 2026-11-04 定）**：积压需求太多，**以单元测试为主快速完成各功能点**；
**先不发布完整服务验证**（deploy + api_smoke + 真机 e2e），待**全部功能点开发完成后**再统一发布测试。

**2026-11-11 更新**：容器环境已修复——「不做整栈验证」仅指**不逐项**验；**批次收口必须补一次** `deploy` + `api_smoke`（含 S-229 登记里明写的整栈验证欠账），DDL 改动需重建库。

**Why**：用户要的是先把缺口补齐、把页面/功能点做完整，而不是每个小改动都跑一遍整栈
（容器重建 + 冒烟 + e2e 很慢）。逐项整栈验证会把吞吐拖垮。

**How to apply**：
- 每个功能点：**先设计步骤**（CLAUDE.md 第 1 条）→ 改代码 → **跑单元测试**拿证据
  （后端 `mvn test` / 前端 `npm run typecheck`）→ commit。
- **不要**每项都 `deploy` + `api_smoke` + e2e；`deploy` 只在整个批次收口时做一次。
- 前端改动至少 `npm run typecheck`；纯文案 / 结构调整 typecheck 即可，前端产物 `static/` 留到批次部署时统一 rebuild。
- 仍守「说真话」：**没跑的验证要说没跑**，别把「应该没问题」当结论。

关联：[[no-container-build-fast-build]]（构建一律宿主）、[[working-honesty-and-hygiene]]、[[hermitix-orbit-frontend-verification]]。
