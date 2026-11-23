import type { ReactNode } from 'react'
import {
  AimOutlined,
  ApiOutlined,
  ApartmentOutlined,
  AppstoreOutlined,
  AuditOutlined,
  BarChartOutlined,
  BellOutlined,
  BgColorsOutlined,
  BugOutlined,
  CalendarOutlined,
  ClockCircleOutlined,
  ClusterOutlined,
  CodeOutlined,
  DashboardOutlined,
  DatabaseOutlined,
  DeploymentUnitOutlined,
  DesktopOutlined,
  ExperimentOutlined,
  FileTextOutlined,
  FlagOutlined,
  HistoryOutlined,
  LayoutOutlined,
  PartitionOutlined,
  PlayCircleOutlined,
  ProjectOutlined,
  PushpinOutlined,
  ReadOutlined,
  ScheduleOutlined,
  SafetyCertificateOutlined,
  SafetyOutlined,
  FontSizeOutlined,
  SettingOutlined,
  ShareAltOutlined,
  TagsOutlined,
  TeamOutlined,
  ThunderboltOutlined,
  ToolOutlined,
  UnorderedListOutlined,
  UserOutlined,
} from '@ant-design/icons'

/** 导航节点（宿主内部的紧凑形状）：渲染时再交给 antd `Menu`。 */
export interface NavNode {
  key: string
  label: ReactNode
  icon?: ReactNode
  children?: NavNode[]
}

/**
 * 菜单图标名 → 组件。插件清单里用**字符串**声明图标（如 `ProjectOutlined`），宿主在此映射为组件——
 * 这样宿主不必知道插件用哪个图标库，未知名字退化为无图标。
 */
export const MENU_ICONS: Record<string, ReactNode> = {
  AimOutlined: <AimOutlined />,
  ProjectOutlined: <ProjectOutlined />,
  ScheduleOutlined: <ScheduleOutlined />,
  CalendarOutlined: <CalendarOutlined />,
  FileTextOutlined: <FileTextOutlined />,
  ReadOutlined: <ReadOutlined />,
  BugOutlined: <BugOutlined />,
  BarChartOutlined: <BarChartOutlined />,
  SettingOutlined: <SettingOutlined />,
  FontSizeOutlined: <FontSizeOutlined />,
  DashboardOutlined: <DashboardOutlined />,
  DatabaseOutlined: <DatabaseOutlined />,
  PartitionOutlined: <PartitionOutlined />,
  ApartmentOutlined: <ApartmentOutlined />,
  ApiOutlined: <ApiOutlined />,
  ClockCircleOutlined: <ClockCircleOutlined />,
  TeamOutlined: <TeamOutlined />,
  SafetyOutlined: <SafetyOutlined />,
  SafetyCertificateOutlined: <SafetyCertificateOutlined />,
  UserOutlined: <UserOutlined />,
  BellOutlined: <BellOutlined />,
  AuditOutlined: <AuditOutlined />,
  AppstoreOutlined: <AppstoreOutlined />,
  CodeOutlined: <CodeOutlined />,
  DesktopOutlined: <DesktopOutlined />,
  ThunderboltOutlined: <ThunderboltOutlined />,
  BgColorsOutlined: <BgColorsOutlined />,
  ExperimentOutlined: <ExperimentOutlined />,
  HistoryOutlined: <HistoryOutlined />,
  DeploymentUnitOutlined: <DeploymentUnitOutlined />,
  ClusterOutlined: <ClusterOutlined />,
  ToolOutlined: <ToolOutlined />,
  UnorderedListOutlined: <UnorderedListOutlined />,
  LayoutOutlined: <LayoutOutlined />,
  // S-89 补齐：路由级图标（看板 / 会议 / 日程 / 便签 / 计划 / 分享 / 类型管理 等）
  TagsOutlined: <TagsOutlined />,
  ShareAltOutlined: <ShareAltOutlined />,
  PushpinOutlined: <PushpinOutlined />,
  FlagOutlined: <FlagOutlined />,
  // 执行监控（executor 菜单声明）——此前未映射 → 左栏这一项静默无图标（compliance 已加自检）
  PlayCircleOutlined: <PlayCircleOutlined />,
}

/** 宿主内置入口的路径（点击跳转用）。 */
export const CORE_PATHS: Record<string, string> = {
  '/': '/',
  '/projects': '/projects',
  // 「项目管理」是宿主内置入口（菜单 key 就是 `pm`）：进去是**一个页签容器**
  pm: '/pm',
  '/settings/config': '/settings/config',
  '/settings/plugins': '/settings/plugins',
  '/settings/system': '/settings/system',
  '/settings/topology': '/settings/topology',
  '/settings/apis': '/settings/apis',
  // 项目资产（**从 `/pm` 页签提为左栏条目**）：这些页本就有独立路由，只是过去被 /pm 页签包着
  board: '/board',
  meetings: '/meetings',
  agenda: '/agenda',
  knowledge: '/knowledge',
  worklogs: '/worklogs',
  diagnosis: '/diagnosis',
}

/** 系统设置组的 key（入口在**左侧栏**，不在顶栏） */
export const SETTINGS_KEY = '/settings'
/** 左侧栏折叠状态的本机存储键 */
export const SIDEBAR_COLLAPSED_KEY = 'hermitix-orbit.sidebar.collapsed'
/** IDE 式标签页（方案 tabs.enabled）已打开页面的本机存储键 */
export const OPEN_TABS_KEY = 'hermitix-orbit.openTabs'

/** 左栏分组（组2 / 组3 / 组4）。条目取**短标签**（设计册口径）；组3 里的看板/会议/…**不由插件下发菜单**
 *  （过去只在 `/pm` 页签里），故这里按路由补齐——是否显示取决于插件**是否真的提供该路由**（见 routePaths）。 */
export const LEFT_GROUPS: {
  title: string
  keys: { key: string; label: string; icon: ReactNode; route?: string }[]
}[] = [
  {
    title: '跨类型',
    keys: [
      { key: 'defect', label: '缺陷管理', icon: <BugOutlined /> },
      { key: 'report', label: '报告中心', icon: <BarChartOutlined /> },
    ],
  },
  {
    // **与出厂布局方案（builtin-default.json）保持一致**（S-236）——
    // 这份常量是「没有布局方案时的回落档」，方案档是主。
    // 此前两边各写一份且**内容不同**（方案档多了「项目管理」这个页签容器 ⇒ 与下面这些重复），
    // 回落档又**少了项目阶段 / 项目计划 / 测试计划**（只在 /pm 页签里、左栏找不到）。
    title: '项目资产',
    keys: [
      { key: 'pm.phases', label: '项目阶段', icon: <ApartmentOutlined />, route: '/phases' },
      { key: 'pm.plan', label: '项目计划', icon: <FlagOutlined />, route: '/plan' },
      { key: 'plan.list', label: '测试计划', icon: <ScheduleOutlined />, route: '/plans' },
      { key: 'board', label: '项目看板', icon: <ProjectOutlined />, route: '/board' },
      { key: 'meetings', label: '项目会议', icon: <TeamOutlined />, route: '/meetings' },
      { key: 'agenda', label: '项目日程', icon: <CalendarOutlined />, route: '/agenda' },
      { key: 'docs', label: '项目文档', icon: <FileTextOutlined /> },
      { key: 'knowledge', label: '项目知识', icon: <ReadOutlined />, route: '/knowledge' },
      { key: 'worklogs', label: '工作汇报', icon: <ScheduleOutlined />, route: '/worklogs' },
      { key: 'diagnosis', label: '问题分析', icon: <AimOutlined />, route: '/diagnosis' },
    ],
  },
  {
    title: '测试支撑',
    keys: [
      { key: 'mock', label: '挡板工具', icon: <ToolOutlined /> },
      { key: 'executor', label: '执行监控', icon: <DesktopOutlined /> },
      { key: 'ops', label: '运维中心', icon: <DeploymentUnitOutlined /> },
      // 性能域的支撑页（监控配置 / 压测引擎 / 测试记录）不再是独立左栏项——S-112/S-119 并入 /perf 页签。
    ],
  },
]

/**
 * 顶栏工作类型已移除（S-80 二轮·用户裁决）：类型切换只在右上角「工作空间切换器」的下拉里，
 * 顶栏不再摆类型节点——此前顶栏 8 类型与右上角下拉重复呈现同一维度。
 */
