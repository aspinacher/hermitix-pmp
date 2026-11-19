import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 计划管理插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'plan.list': lazy(() => import('./PlanList')),
  'plan.detail': lazy(() => import('./PlanDetail')),
} satisfies PluginPages
