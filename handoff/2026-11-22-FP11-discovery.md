# 交接 · FP-11 旧表 drop 深度勘察（2026-11-22）

## 任务状态
FP-11（旧处理器/端点/页面/旧表删除）勘察完成——**旧表依赖网比初勘察预期深，需按运行时迁移定稿施工，不是简单删表**。
monorepo main=d51c83d 已推 gitee，工作树干净。

## 精确依赖图（本轮实测）
1. **ops_node 真死**：0 行 / 0 smoke 依赖 / manifest 无路由 / 仅注释与退役代码引用 → **可安全 drop**（node.* 10 键 + OpsNodeHandler + EngineInstallHandler 1 处引用需同步清）。
2. **ops_action 活**：OpsPipelineHandler:168 经 `action.select` 读 ops_action 供 pipeline 步骤模板解析（R3-2 资源化未覆盖此读路径）→ 迁移需把步骤模板解析切 ActionTemplate 资源。
3. **ops_interpreter 活**：OpsSupport.interpreter/interpreterCommand/interpreterExtension 经 `interpreter.byCode` 读 ops_interpreter——pipeline 脚本语言注册表（S-277 语义）→ 迁移需解释器注册表独立化（或声明保留为配置数据）。
4. **ops_pipeline/ops_run 活**：编排运行时存储，smoke 18 处依赖 /ops/pipelines/{id}/run 与 /ops/runs/{runId} 运行时面（R5-2 明确保留）→ 退役需编排运行时迁新存储。

## 已试方案与结论
- 初勘察（44 册时期）判「前 3 零活引用」不成立——本轮逐 handler grep 实证 ops_action/ops_interpreter 均为活引用。
- smoke 依赖扫描实证：/ops/actions、/ops/nodes、/ops/interpreters、/ops/device-types 端点 0 依赖；仅 pipelines/run 运行时面 18 处依赖。
- manifest 死路由：interpreters CRUD 5 条 + device-types CRUD 5 条（device-types 表保留但 usedByNodes 引用 ops_node 需改）+ pipelines/run + runs 共 15 条待裁。

## 进度与下一步
- 下轮施工方案定稿（建议）：drop ops_node（安全项先行）→ 步骤模板解析迁 ActionTemplate → 解释器注册表独立化 → 编排运行时迁新存储 → 最后 drop 其余旧表 → grep 残留归零。
- FP-11 验收标准「grep 残留归零」建议重新核义：pipeline/run 运行时面端点保留为合法终态（R5-2 已明确），残留归零指**旧表读写代码**而非运行时端点。
- 白板已更新 v27（S-309 R5 收官态，FP-11 唯一剩余）。
