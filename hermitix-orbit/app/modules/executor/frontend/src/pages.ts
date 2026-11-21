import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 执行调度中心插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'executor.list': lazy(() => import('./NodeList')),
} satisfies PluginPages
