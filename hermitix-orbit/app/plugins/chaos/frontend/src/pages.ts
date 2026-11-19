import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/** 混沌测试插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。 */
export default {
  'chaos.home': lazy(() => import('./Chaos')),
  // 演练场景（S-147 P1）：一次故障注入的定义
  'chaos.scenarios': lazy(() => import('./ChaosScenes')),
  // 故障模板库（S-147 P1）：故障类型 -> 注入参数 schema + 默认稳态假设
  'chaos.faultTemplates': lazy(() => import('./ChaosFaultTemplates')),
} satisfies PluginPages
