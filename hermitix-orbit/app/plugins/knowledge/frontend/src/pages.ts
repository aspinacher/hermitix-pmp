import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 知识库插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'knowledge.list': lazy(() => import('./KnowledgeBoard')),
} satisfies PluginPages
