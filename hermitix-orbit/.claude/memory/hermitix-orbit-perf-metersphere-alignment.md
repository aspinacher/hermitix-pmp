---
name: hermitix-orbit-perf-metersphere-alignment
description: "性能测试模块（spec-performance）的产品基准＝MeterSphere：场景只是容器、压力参数归线程组、编辑独立整页、去重入口"
metadata:
  node_type: memory
  type: feedback
---

用户在 2026-10-06 把 hermitix-orbit **性能测试模块**的设计基准定为 **MeterSphere**，要求「不要保留原设计」：

1. **压测场景只是容器**——只有 名称 / 标签 / 描述（+ 脚本、参数化文件），**不承载** 目标 TPS / 并发数 /
   压测时长等**压力参数**（这些**属于场景内的线程组**）。原设计把同一批参数既挂场景又挂线程组，运行时以谁为准含糊。
2. **页面形态照 MeterSphere**：场景是**行式列表**；**场景编辑是独立整页**（`/perf/scenario/:id`），**不是抽屉/弹窗**。
   性能工作空间的菜单 = **测试场景 / 测试记录 / 监控配置 / 资源池**（原先的 压测计划/执行/报告 等入口统一并入
   「测试记录」；`plan`/`executor`/`report` 的菜单 `workTypes` 去掉 `performance`，页面与后端仍保留）。
3. **`/perf` 现为「一个页面 + 三个子页签」**（`PerfWorkspace`）：场景列表 / 场景设计 / 执行编排；
   「场景列表」点行 → **同页切到「场景设计」**（不跳路由），独立路由 `/perf/scenario/:id` 仍保留供深链。

**How to apply**：改性能测试页面/字段前先问「MeterSphere 是这么做的吗」；**别往场景实体加压力参数**
（加到线程组）、别把编辑页塞回抽屉。菜单名保持四字，见 [[autonomy-when-to-decide]]。前端在 `app/modules/spec-performance/frontend/src/`。

关联：[[autonomy-when-to-decide]]、[[hermitix-orbit-plugin-system]]。
