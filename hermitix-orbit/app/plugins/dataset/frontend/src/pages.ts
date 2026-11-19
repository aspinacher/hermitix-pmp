import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 测试数据集插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'dataset.list': lazy(() => import('./DatasetList')),
} satisfies PluginPages
