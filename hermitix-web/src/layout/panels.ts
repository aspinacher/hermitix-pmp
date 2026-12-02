/**
 * panels.ts —— 骨架期工作台面板登记表。
 *
 * 定位说明（反硬编码纪律边界）：本表是「应用组成定义」，与路由表同级——
 * 声明工作台由哪些面板构成及其最小尺寸，不是业务字典、种子数据或用户数据。
 * 各垂直切片交付时以真实面板注册替换本表（布局引擎与持久化不变）；
 * 面板内容一律为占位说明，不附虚构业务数值（IR-17：不用演示数据冒充业务事实）。
 */

import type { PanelDefinition } from './layout.model';

export const WORKSPACE_PANELS: readonly PanelDefinition[] = [
  {
    id: 'my-todo',
    title: '我的待办',
    minW: 3,
    minH: 2,
    placeholder: '跨域待办聚合（FR-M28／M04／M17）随 MGMT-09／CORE-05 切片注册；计数与各域明细同源，骨架期不附虚构数值。',
  },
  {
    id: 'plan-progress',
    title: '测试计划进度',
    minW: 4,
    minH: 3,
    placeholder: '计划口径汇总（FR-M09）：进度来自真实执行记录，无执行证据的完成态置灰，随 QA-03 切片注册。',
  },
  {
    id: 'recent-release',
    title: '最近发布',
    minW: 3,
    minH: 2,
    placeholder: '发布检查与验收状态（FR-M07）随 REL-01 切片注册；未通过检查禁发布。',
  },
  {
    id: 'defect-trend',
    title: '缺陷动态',
    minW: 3,
    minH: 2,
    placeholder: '缺陷分类统计与明细一致（FR-M11），随 QA-04 切片注册；关闭留验证记录。',
  },
  {
    id: 'ops-alerts',
    title: '值班告警',
    minW: 3,
    minH: 2,
    placeholder: '值班事件与告警（FR-M17）随 OPS-03 切片注册；事件可分派和升级。',
  },
];