import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 工作汇报插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'daily.list': lazy(() => import('./DailyBoard')),
} satisfies PluginPages
