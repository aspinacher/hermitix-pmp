import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 问题分析插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'diag.list': lazy(() => import('./DiagBoard')),
} satisfies PluginPages
