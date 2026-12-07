# 治理批-技术债盘点与attachMinutes接线

## 1. 技术债盘点（机器化扫描）

- TODO/FIXME＝0（无烂尾标记）；
- 唯一占位＝PortfolioService 3 个 P2 端口（code->0 已标注待接——接线需 CR/Release 域加 projectCode 字段，P2 批准后做）；
- 审计分轨口径已落实。

## 2. 打磨落地

- CollaborationService.attachMinutes 从 no-op 接入 AuditService（操作留痕五元组——同 OpsService.runAction 口径）；
- CollaborationController 同步注入审计仓（InMemoryCollabAuditRepository）。

## 3. 回归证据

- 全量测试 346 全绿；verify-all 19 门禁 rc=0。

## 4. 架构口径

- no-op 方法是隐性技术债——打磨轮把「演示期 no-op」逐个接真实实现（本批第 1 个）。

