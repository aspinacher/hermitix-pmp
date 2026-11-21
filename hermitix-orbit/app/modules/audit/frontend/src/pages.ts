import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/**
 * 审计日志插件的页面注册表：**路由 key → 页面组件**。
 *
 * <p>key 与 `plugin.json` 的 `frontend.routes[].key` 一一对应；宿主在编译期把各插件的这份表
 * 汇总成总表（`app/frontend/src/plugin/registry.ts`），运行期按后端清单里的 key 取组件。
 * 用 `lazy` 声明使每个页面仍是独立 chunk、按路由加载。</p>
 */
export default {
  'audit.list': lazy(() => import('./AuditLogList')),
} satisfies PluginPages
