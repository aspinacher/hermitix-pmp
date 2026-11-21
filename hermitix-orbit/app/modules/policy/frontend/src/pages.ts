import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 测试规范插件页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'policy.list': lazy(() => import('./PolicyList')),
} satisfies PluginPages
