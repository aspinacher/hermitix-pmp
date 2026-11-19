import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 用户与权限插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'rbac.list': lazy(() => import('./UserList')),
  'rbac.roles': lazy(() => import('./RoleList')),
  'rbac.departments': lazy(() => import('./DepartmentList')),
} satisfies PluginPages
