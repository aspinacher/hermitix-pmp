# FR-M30 前端实现 vs 原型契约对审报告

- 日期：2026-12-06
- 类型：对审记录（实现现状盘点，非返工单）
- 依据：`product/design-docs/page-layout-spec.md` §7 七条契约 vs `hermitix-web/src/layout/` 实际实现（BASE-03 交付）

## 1. 逐条对审结论

| # | 契约 | 实现落点 | 结论 |
|---|---|---|---|
| 1 | 栅格＋四断点分图、切视口不覆盖不丢失 | `layout.config.ts`（BREAKPOINT_DEFS lg≥1440/md≥1024/sm≥768/xs，列数 12/12/8/4；FALLBACK=xs）＋`layout.model.ts`（LayoutMap 按断点分图）＋`useWorkspaceLayout.ts`（matchMedia 实算切活动布局） | **已实现**（阈值与解法 §3.5 一致，config 单一真源） |
| 2 | 编辑态四件套＋拖拽实时预览＋缩放＋脏徽标 | `Workspace.tsx`：工具条四按钮（编辑/保存/恢复/重置）、Pointer 拖拽＋`pointerDeltaToCells` 按格步进、预览态 `preview` 字段、右下缩放手柄、未保存脏徽标 | **已实现** |
| 3 | 冲突语义（(y,x) 后者下推＋垂直紧凑）＋WYSIWYG | `layout.model.ts`：`resolveCollisions`＋`compactVertical`（不变量 1/2 声明）；预览与提交同一 `movePanel`/`resizePanel` 纯函数（同一算法的直接保证） | **已实现** |
| 4 | 键盘可达（方向键移动/Shift 缩放） | `Workspace.tsx`：`onKeyDown`（行 261）＋Arrow×4（157-160）＋shiftKey（167） | **已实现**（有实现；等价性细节建议 AUTH 后做一次真实键盘走查） |
| 5 | 持久化＋版本不符整块作废回落默认＋保存失败显式提示 | `layout.storage.ts`：`normalizePreference` 返回 null（版本/结构不符）→ 调用方回落默认；`LayoutStorageError` 上抛 UI 显式提示（禁静默吞）；SCHEMA_VERSION=1 | **已实现** |
| 6 | 权限一致（无权限面板不渲染不进计数） | `panels.ts` 无权限字段；`Workspace.tsx` 无过滤 | **骨架期未到期**（依赖 AUTH-01 会话/权限；交付 AUTH-01 时须补面板级权限约束——登记为待办，不视为缺陷） |
| 7 | 跨设备同步（BASE-02 就绪前提，未就绪记未验） | 本地 localStorage 有效，无同步代码 | **口径正确**（同步项已在需求 FR-M30 验收点记未验） |

## 2. 测试覆盖（现有）

`Workspace.test.tsx` 已覆盖（vitest：tsc＋test＋build 全绿）：固定断点渲染、保存/恢复/重置、存储损坏回落、保存失败提示、冲突与紧凑。

## 3. 派生的待办（登记，不动手）

| # | 待办 | 触发 |
|---|---|---|
| T1 | 面板级权限过滤（§7-6）：`PanelDefinition` 增权限点字段，Workspace 按「我的权限」过滤，无权限面板不渲染不进布局持久化 | AUTH-01 会话交付时 |
| T2 | 键盘操作与指针操作的等价性真实走查（焦点序、屏幕阅读器标注） | 前端 slices 联调时 |
| T3 | 跨设备同步接线（用户偏好接口 BASE-02 就绪后） | BASE-02 关闭后 |

## 4. 结论

§7 七条契约中 5 条已在 BASE-03 完整落地、1 条口径正确（未验登记）、1 条未到期（权限，已转待办 T1）——**FR-M30「不依赖外部实例部分」的交付质量与设计契约一致，无半成品缺口**。

