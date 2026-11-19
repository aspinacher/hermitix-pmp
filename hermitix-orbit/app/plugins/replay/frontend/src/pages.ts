import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 流量回放插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'replay.home': lazy(() => import('./Replay')),
} satisfies PluginPages
