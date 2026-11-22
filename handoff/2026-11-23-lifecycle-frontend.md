# 交接 · lifecycle 前端全量交付（2026-11-23，3469235）

## 任务状态
**lifecycle 域 LC-01~10 后端 + 前端全量交付**：9 个新页面（双子代理 lc-front-a / lc-front-b 并行）+ pages.ts 11 键注册 + module.json 前端路由 9 新增 + 菜单 10 项（RTM 补菜单入口修合规「路由不失孤」）。monorepo main=3469235 已推 gitee，栈已部署。

## 前端页面清单（app/modules/lifecycle/frontend/src/）
- RequirementList.tsx（需求列表 + Drawer 评审时间线/登记 + 关联挂接）
- RtmView.tsx（RTM 矩阵 + 缺口标红 + CSV 导出 + 筛选）
- ReviewList.tsx（按对象分组评审 + 意见动态行 REJECT 强制 + 基线设置/查询）
- ReleaseList.tsx（发布 CRUD + 检查单三组 textarea/勾选 ❎强制备注 + finalize/回滚）
- AcceptanceList.tsx（验收单 + items 动态行 + passRate + 结论拦截双保险）
- SprintBoard.tsx（迭代卡片墙 + 工作区 Drawer 工时表/登记 warn/进度 Statistic + 状态流转）
- RiskChangeBoard.tsx（风险/变更双区块，CLOSED 强制 closeNote、非 PENDING 禁用评审）
- DutyEventBoard.tsx（排班 + 事件 EVT 流转三步、RESOLVE 强制 rootCause、响应时长现算）
- RetroBoard.tsx（复盘卡片 + 快照聚合卡 + 三栏条目 ACTION 强制 owner + 逾期标红 + 素材挂接）

## 验证
前端构建成功（vite，11 chunk 产出）+ tsc 新文件 0 错 + deploy 指纹过 + 冒烟 892/0 + 合规 33/33 + doc_lint 过 + 推送过

## 已知事项（非本批引入）
mock/frontend/src/MockInstanceForm.tsx(95,18) TS2304 parseSpec 未定义——tsc 全量报（vite build 不受影响），mock 域遗留，待归属窗口修

## 并行前端教训
pages.ts/module.json 由主会话预收口后，两子代理零共享文件冲突；「构建期间对方文件缺失」的预期报错在双方文件落地后自动消失；tsc 全量是最终判据

## 下一步
施工队列 B3/B4/B5 存量项；mock TS2304 修复转 mock 域窗口
