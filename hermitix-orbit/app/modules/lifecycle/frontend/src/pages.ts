import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** lifecycle 模块页面注册表（S-312 LC-01 立项单起步）。 */
export default {
  'charter.list': lazy(() => import('./CharterList')),
  'charter.detail': lazy(() => import('./CharterDetail')),
} satisfies PluginPages
