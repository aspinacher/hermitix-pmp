import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 缺陷管理插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'defect.list': lazy(() => import('./DefectList')),
  'defect.detail': lazy(() => import('./DefectDetail')),
  'defect.categories': lazy(() => import('./DefectCategories')),
} satisfies PluginPages
