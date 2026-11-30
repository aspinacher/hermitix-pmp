# hermitix-pmp

> 项目全生命周期实施管理平台：管理轮与工具轮双轮一体。当前处于新需求评审阶段，新系统尚未实现，旧实现和旧测试结论不属于当前交付基线。

## 当前评审交付物

| 文档 | 用途 |
|---|---|
| `docs/需求文档-v1.md` | 项目目标、范围、角色、功能与非功能需求、验收标准、待确认问题 |
| `docs/解决方案-v1.md` | 总体架构、核心模块、关键流程、主要约束、技术决策与方案取舍 |
| `docs/实施计划-v1.md` | 阶段、最小交付任务、里程碑、相对排期、责任、依赖与风险应对 |

三件文档均为评审稿。实施必须先关闭其中标记为 P0 的待确认事项，不得把旧文档中的历史状态当作新系统事实。

## 旧文档备份

旧六册文档已完整移动至 `backup/docs-legacy-20261130/`，仅作为新文档的提炼输入与历史参考。备份目录不是现行规格来源，不得直接指导新代码实现。

## 其他资产

- `product/prototypes/`：页面结构与交互参考，不作为真实业务验收证据。
- `tools/doclint/delivery_gate.py`：当前三件交付物的结构、计数、编号和链接门禁。
- `backup/pre-rewrite-20261130-0544`：旧实现移除前的 Git 备份分支。

## 验证

```bash
python tools/doclint/delivery_gate.py
python product/prototypes/tools/build.py
python product/prototypes/tools/verify_output.py
```

当前验证只覆盖文档与原型资产，不代表业务功能、接口、数据库、部署或安全验收已通过。
