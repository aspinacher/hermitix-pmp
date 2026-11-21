import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 交付域聚合模块页面注册表（S-312 M2-3：daily+note+report+testcase+dataset+docs+defect+plan+knowledge）。 */
export default {
  // —— daily ——
  'daily.board': lazy(() => import('./DailyBoard')),
  // —— report ——
  'report.list': lazy(() => import('./ReportList')),
  'report.detail': lazy(() => import('./ReportDetail')),
  // —— testcase ——
  'case.list': lazy(() => import('./CaseList')),
  'testcase.detail': lazy(() => import('./CaseDetail')),
  // —— dataset ——
  'dataset.list': lazy(() => import('./DatasetList')),
  // —— docs ——
  // 文档工作区：/docs 与 /docs/:id 是同一个组件（左文档树 + 右编辑器，:id 只是预选一篇）
  'doc.list': lazy(() => import('./DocWorkspace')),
  'doc.editor': lazy(() => import('./DocWorkspace')),
  // 匿名分享页：未登录也能打开（宿主把匿名路由挂在登录墙之外）
  'doc.share': lazy(() => import('./DocShare')),
  // —— defect ——
  'defect.list': lazy(() => import('./DefectList')),
  'defect.detail': lazy(() => import('./DefectDetail')),
  'defect.categories': lazy(() => import('./DefectCategories')),
  // —— plan ——
  'plan.list': lazy(() => import('./PlanList')),
  'plan.detail': lazy(() => import('./PlanDetail')),
  // —— knowledge ——
  'knowledge.list': lazy(() => import('./KnowledgeBoard')),
} satisfies PluginPages
