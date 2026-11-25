# Issue tracker: Local Markdown

Issues and specs for this repo live as markdown files in `.scratch/`.

本仓库远程为 gitee（`https://gitee.com/aspinacher/hermitix.git`，**唯一远程**；内网自建 gogs 的 `origin` 已整体移除），非 GitHub/GitLab，
故采用本地 markdown 方案：不调用 `gh` / `glab`，问题与规格以文件形式落在仓库内。

## Conventions

- One feature per directory: `.scratch/<feature-slug>/`
- The spec is `.scratch/<feature-slug>/spec.md`
- Implementation issues are one file per ticket at `.scratch/<feature-slug>/issues/<NN>-<slug>.md`,
  numbered from `01`, never a single combined tickets file
- Triage state is recorded as a `Status:` line near the top of each issue file
  (see `docs/agents/triage-labels.md` for the role strings)
- Comments and conversation history append to the bottom of the file under a `## Comments` heading

## 本仓库附加约定

- `.scratch/` 属于临时工作区，不进版本控制（如未忽略请勿提交）。
- 平台级设计文档不在 `.scratch/`，而在 `docs/开发手册/设计方案/`（按模块分册，索引见其 `README.md`）。
  写 issue / spec 时可引用对应分册，但不要把设计正文复制进 issue。
- **重构/走查类任务的方案**（不是"缺陷 issue"，而是"改法 + 证据 + 不宜动判定"）也落
  `.scratch/<工作流>/<主题>.md`（如 `.scratch/refactor/proposal.md`）：含侦察结论、实施项、
  验证口径、明确不做的项及理由。这样即使会话结束，下一位也能接着做。
- **走查的产出同样要落盘**：走查发现的**每个缺陷一个 issue 文件**
  （`.scratch/<feature>/issues/NN-<slug>.md`），并加一份 `summary.md` 串起来。
  已修掉的也要记——含现象/根因/修复/测试/教训，**这才是最有复利价值的部分**
  （下次同类问题直接照根因查，不用重新踩）。实例：`.scratch/review-20261101/`。
  **"审过但没问题"的结论也要记**（写明结论与判据），否则下次还得重审一遍。

## When a skill says "publish to the issue tracker"

Create a new file under `.scratch/<feature-slug>/` (creating the directory if needed).

## When a skill says "fetch the relevant ticket"

Read the file at the referenced path. The user will normally pass the path or the issue number directly.

## Wayfinding operations

Used by `/wayfinder`. The **map** is a file with one **child** file per ticket.

- **Map**: `.scratch/<effort>/map.md` (the Notes / Decisions-so-far / Fog body).
- **Child ticket**: `.scratch/<effort>/issues/NN-<slug>.md`, numbered from `01`, with the question in the body.
  A `Type:` line records the ticket type (`research`/`prototype`/`grilling`/`task`);
  a `Status:` line records `claimed`/`resolved`.
- **Blocking**: a `Blocked by: NN, NN` line near the top. A ticket is unblocked when every file it lists is `resolved`.
- **Frontier**: scan `.scratch/<effort>/issues/` for files that are open, unblocked, and unclaimed; first by number wins.
- **Claim**: set `Status: claimed` and save before any work.
- **Resolve**: append the answer under an `## Answer` heading, set `Status: resolved`, then append a context
  pointer (gist + link) to the map's Decisions-so-far in `map.md`.
