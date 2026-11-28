import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 缺陷域页面注册表：路由 key 与拆分前保持兼容。 */
export default {
  'defect.list': lazy(() => import('./DefectList')),
  'defect.detail': lazy(() => import('./DefectDetail')),
  'defect.categories': lazy(() => import('./DefectCategories')),
  'defect.stats': lazy(() => import('./DefectStatsPage')),
} satisfies PluginPages
