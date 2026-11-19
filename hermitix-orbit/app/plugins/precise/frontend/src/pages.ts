import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 精准测试插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'precise.home': lazy(() => import('./Precise')),
} satisfies PluginPages
