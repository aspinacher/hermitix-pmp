import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 路由 key → 页面组件（宿主构建期按清单里的 key 取用）。 */
const pages: PluginPages = {
  'spec-automation.list': lazy(() => import('./ScriptList')),
}

export default pages
