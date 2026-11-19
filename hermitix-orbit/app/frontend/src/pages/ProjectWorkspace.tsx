import { useMemo, useState } from 'react'
import { Result, Tabs, Typography } from 'antd'
import type { TabsProps } from 'antd'
import { PluginErrorBoundary } from '../plugin/PluginErrorBoundary'
import { PluginPage } from '../plugin/PluginPage'
import { usePluginShell } from '../plugin/PluginShellContext'
import { useProject } from '../project/ProjectContext'
import ProjectIterations from './ProjectIterations'

/**
 * 项目管理（路由 `/pm`，**左侧栏「项目管理」入口**）：把几个页面**收在一个页签里切换**——
 * **看板 / 日历 / 测试计划**，它们在导航栏里不再各占一项。
 *
 * <p>各页面仍由各自**插件**提供（清单 `frontend.routes` 里的 `board.view` / `pm.agenda` / `plan.list`），
 * 宿主只负责：画页签、按**权限点**与**工作类型**过滤（路由声明了 `workTypes` 的就只在该类型下出现，
 * 与菜单同口径）、把工作空间上下文交给 {@link PluginPage} 注入。未启用的插件自然少一个页签。</p>
 */
const TABS: { key: string; label: string }[] = [
  { key: 'board.view', label: '项目看板' },
  { key: 'pm.phases', label: '项目阶段' },
  { key: 'pm.agenda', label: '项目日程' },
  { key: 'plan.list', label: '测试计划' },
  { key: 'pm.plan', label: '项目计划' },
  { key: 'pm.meetings', label: '项目会议' },
  { key: 'project.iterations', label: '项目迭代' },
  { key: 'daily.list', label: '工作汇报' },
  { key: 'knowledge.list', label: '项目知识' },
  { key: 'diag.list', label: '问题分析' },
]

export default function ProjectWorkspace() {
  const { frontends } = usePluginShell()
  const { workType } = useProject()
  const [active, setActive] = useState(TABS[0].key)

  const items = useMemo<NonNullable<TabsProps['items']>>(() => TABS.flatMap((tab) => {
    // 迭代是**宿主内置页**（内核表 `sys_project_iteration`），不来自插件
    if (tab.key === 'project.iterations') {
      return [{ key: tab.key, label: tab.label, children: <ProjectIterations /> }]
    }
    const owner = frontends.find((plugin) => plugin.routes.some((route) => route.key === tab.key))
    const route = owner?.routes.find((item) => item.key === tab.key)
    if (!owner || !route) {
      return []
    }
    // 与菜单一个口径：声明了 workTypes 的页面只在该工作类型下出现（如「测试计划」在性能测试下没有）
    if (route.workTypes && workType && !route.workTypes.includes(workType)) {
      return []
    }
    return [{
      key: tab.key,
      label: tab.label,
      children: (
        <PluginErrorBoundary label={owner.name}>
          <PluginPage plugin={owner} route={route} />
        </PluginErrorBoundary>
      ),
    }]
  }), [frontends, workType])

  if (items.length === 0) {
    return (
      <Result
        status="info"
        title="尚未启用相关功能模块"
        subTitle={<Typography.Text type="secondary">
          看板 / 日历 / 测试计划分别由 project-board 与 plan 插件提供；
          请管理员在「系统设置 › 插件管理」里启用。
        </Typography.Text>}
      />
    )
  }

  return (
    <Tabs
      activeKey={items.some((item) => item?.key === active) ? active : String(items[0]?.key)}
      onChange={setActive}
      items={items}
    />
  )
}
