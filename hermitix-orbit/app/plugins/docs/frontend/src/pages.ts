import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 项目文档插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  // 文档工作区：`/docs` 与 `/docs/:id` 是**同一个组件**（左边文档树 + 右边编辑器，:id 只是预选一篇）
  'doc.list': lazy(() => import('./DocWorkspace')),
  'doc.editor': lazy(() => import('./DocWorkspace')),
  // 匿名分享页：未登录也能打开（宿主把匿名路由挂在登录墙之外）
  'doc.share': lazy(() => import('./DocShare')),
} satisfies PluginPages
