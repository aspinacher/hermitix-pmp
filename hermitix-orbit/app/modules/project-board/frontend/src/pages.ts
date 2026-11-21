import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 看板插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'board.view': lazy(() => import('./BoardView')),
  'pm.agenda': lazy(() => import('./CalendarView')),
  'pm.wall': lazy(() => import('./NoteWall')),
  'pm.meetings': lazy(() => import('./MeetingView')),
  'pm.plan': lazy(() => import('./ProjectPlan')),
  'pm.phases': lazy(() => import('./PhaseView')),
  // 匿名分享页：未登录也能看（宿主把匿名路由挂在登录墙之外）
  'board.share': lazy(() => import('./BoardShare')),
} satisfies PluginPages
