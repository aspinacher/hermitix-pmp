import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/**
 * 开放集成插件的页面注册表（key 对应 module.json 的 frontend.routes[].key）。
 *
 * <p>三页同属「开放集成」域（域册 M05）：API 客户端 / Webhook 订阅 / 外部连接器。</p>
 */
export default {
  'open.clients': lazy(() => import('./ApiKeyList')),
  'open.webhooks': lazy(() => import('./WebhookList')),
  'open.connectors': lazy(() => import('./ConnectorList')),
} satisfies PluginPages
