/**
 * workspacePanels.tsx —— 工作台面板注册表（UI 层；真实内容接入后的口径）。
 *
 * 口径（2026-12-08 治理批）：
 *   - 「我的待办」面板接**真实待审批计数**（FR-M28 审批中心真源，M06/M26/M07 三源），
 *     不再显示「随 MGMT-09 切片注册」——该切片已交付，占位说明此时就是**说谎文案**。
 *   - 其余面板尚未有对应切片交付，其占位说明保留「随 XX 切片注册」并注明当前状态，
 *     禁提前宣称未交付的能力（IR-17：不冒充已实现）。
 *   - 计数为 0 是正常业务态（无待办），禁用「—」或演示数值冒充。
 *
 * <p>依赖注入纪律：面板内容渲染器**不直接依赖 AuthProvider**——Workspace 组件必须
 * 能在无会话上下文中独立渲染与测试（布局引擎与认证解耦）。真实内容渲染器由页面层
 * （WorkspacePage）组装后经 `panels` prop 传入。
 */

import type { PanelDefinition } from './layout.model';

/** 面板登记表（默认：无真实内容，全部为占位说明） */
export const WORKSPACE_PANELS: readonly PanelDefinition[] = [
  {
    id: 'my-todo',
    title: '我的待办',
    minW: 3,
    minH: 2,
    placeholder: '跨域待办聚合（FR-M28）已接入审批中心真源。',
  },
  {
    id: 'plan-progress',
    title: '测试计划进度',
    minW: 4,
    minH: 3,
    placeholder: '计划口径汇总（FR-M09）：进度来自真实执行记录，无执行证据的完成态置灰——随 QA-03 切片注册，尚未交付。',
  },
  {
    id: 'recent-release',
    title: '最近发布',
    minW: 3,
    minH: 2,
    placeholder: '发布检查与验收状态（FR-M07）随 REL-01 切片注册，尚未交付；未通过检查禁发布。',
  },
  {
    id: 'defect-trend',
    title: '缺陷动态',
    minW: 3,
    minH: 2,
    placeholder: '缺陷分类统计与明细一致（FR-M11）随 QA-04 切片注册，尚未交付；关闭留验证记录。',
  },
  {
    id: 'ops-alerts',
    title: '值班告警',
    minW: 3,
    minH: 2,
    placeholder: '值班事件与告警（FR-M17）随 OPS-03 切片注册，尚未交付；事件可分派和升级。',
  },
];
