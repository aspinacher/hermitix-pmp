import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 用例管理插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'case.list': lazy(() => import('./CaseList')),
  'testcase.detail': lazy(() => import('./CaseDetail')),
} satisfies PluginPages
