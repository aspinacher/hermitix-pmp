import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/**
 * 运维中心页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。
 *
 * S-309 R5 收口：旧四页（编排/设备/动作/设备类型）删除，统一由资源浏览器承接；
 * /ops/resources 保留为到制品库的重定向（旧书签兼容）。
 */
export default {
  'ops.resources': lazy(() => import('./OpsResourcesRedirect')),
  'ops.browser': lazy(() => import('./OpsResourceBrowser')),
} satisfies PluginPages
