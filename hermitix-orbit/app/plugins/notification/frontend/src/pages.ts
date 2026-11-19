import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 通知服务插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'notification.list': lazy(() => import('./ChannelList')),
  'msg.session': lazy(() => import('./MsgSession')),
} satisfies PluginPages
