import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 报告聚合插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'report.list': lazy(() => import('./ReportList')),
  'report.detail': lazy(() => import('./ReportDetail')),
} satisfies PluginPages
