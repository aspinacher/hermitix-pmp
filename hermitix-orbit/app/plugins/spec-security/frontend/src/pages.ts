import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 路由 key → 页面组件（宿主构建期按清单里的 key 取用）。 */
const pages: PluginPages = {
  'spec-security.list': lazy(() => import('./SecCaseList')),
}

export default pages
