import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/**
 * lifecycle 模块页面注册表（S-312 LC-01~10）。
 *
 * <p>页面文件由 LC-01（charter）与 LC-02~10 前端批次交付；每页调用的接口走
 * 「裸路径 + 运行时路由表自动补项目前缀」机制（S-230，见宿主 api/scope）。</p>
 */
export default {
  'charter.list': lazy(() => import('./CharterList')),
  'charter.detail': lazy(() => import('./CharterDetail')),
  'requirement.list': lazy(() => import('./RequirementList')),
  'rtm.view': lazy(() => import('./RtmView')),
  'review.list': lazy(() => import('./ReviewList')),
  'release.list': lazy(() => import('./ReleaseList')),
  'acceptance.list': lazy(() => import('./AcceptanceList')),
  'sprint.board': lazy(() => import('./SprintBoard')),
  'riskchange.board': lazy(() => import('./RiskChangeBoard')),
  'dutyevent.board': lazy(() => import('./DutyEventBoard')),
  'retro.board': lazy(() => import('./RetroBoard')),
} satisfies PluginPages
