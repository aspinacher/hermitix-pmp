import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/**
 * 路由 key → 页面组件（宿主构建期按清单里的 key 取用）。
 *
 * <p><b>性能子页在顶栏</b>（S-141；S-160 起顺序＝脚本设计 / 场景设计 / 场景编排 / 测试记录 / 监控配置 /
 * 压测引擎）：各是一条路由，由宿主顶栏（布局方案的 `top`，按工作类型显隐）切换——
 * 页面内**不再有**那排页签（原 `PerfWorkspace` 已删）。</p>
 */
const pages: PluginPages = {
  // 脚本设计（顶栏）：脚本行式列表
  'spec-performance.list': lazy(() => import('./PerfScenarios')),
  'spec-performance.surveys': lazy(() => import('./PerfSurveys')),
  'spec-performance.surveyEdit': lazy(() => import('./PerfSurveyEdit')),
  'spec-performance.deployConfig': lazy(() => import('./DeployConfig')),
  // 场景设计（顶栏，S-160）：定义场景＝脚本的组合 + 串/并行 + 场景级引擎·池·延时
  'spec-performance.scenes': lazy(() => import('./PerfScenes')),
  // 场景编排（顶栏，S-160）：把场景组合成执行调度（顺序 / 排队 / 定时 / 触发执行）
  'spec-performance.plans': lazy(() => import('./PerfPlans')),
  // 测试记录（顶栏）：每次压测执行的记录列表
  'spec-performance.records': lazy(() => import('./PerfRecords')),
  // 测试记录详情：概览指标 + 请求统计 + 错误记录
  'spec-performance.recordDetail': lazy(() => import('./PerfRecordDetail')),
  // 监控配置（顶栏）：被压测机上的 node_exporter 清单
  'spec-performance.monitors': lazy(() => import('./PerfMonitors')),
  // 压测引擎（顶栏）：执行机资源池
  'spec-performance.pools': lazy(() => import('./PerfPools')),
  // 引擎安装包（平台级页）：JMeter / JDK 官方发布包的台账——上传 / 下载 / 删除；
  // 与「压测引擎」（＝资源池，管机器分组）是两回事，别混（S-158 P1 / S-34）
  'spec-performance.enginePacks': lazy(() => import('./PerfEnginePacks')),
  // 脚本编辑：独立整页入口（列表点名称进入；也供深链 /perf/scenario/:id）
  'spec-performance.editor': lazy(() => import('./PerfScenarioEditor')),
  // 压测脚本工作台（S-98b W3）：独立整页（列表/深链 /perf/workbench/:id）
  'spec-performance.workbench': lazy(() => import('./PerfWorkbench')),
  // 报告模板（子页，S-192 补缺）：正式报告正文模板——此前只有接口没有页面，入口在「测试记录」工具条
  'spec-performance.reportTemplates': lazy(() => import('./PerfReportTemplates')),
}

export default pages
