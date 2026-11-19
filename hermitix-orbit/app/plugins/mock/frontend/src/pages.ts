import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/**
 * 挡板插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。
 *
 * <p><b>S-225 的信息架构</b>：**列表页 + 点进去是 IDE**——
 * 「挡板管理」（管全部挡板的索引：搜索 / 筛选 / 分页 / 行内动作）→
 * 「挡板脚本 · {实例名}」（编辑**一个**挡板的交易）。</p>
 *
 * <p><b>为什么不是「IDE 里三栏」</b>：列表页能承载搜索与筛选，IDE 承载不了——
 * 「挡板多的时候不好用」的**本质是缺一个能总览的入口**，把实例下拉换成三栏左列，
 * 只是把同样的问题挪个位置。</p>
 */
export default {
  // 挡板管理：列表页（管全部挡板）
  'mock.list': lazy(() => import('./MockList')),
  // 挡板脚本：IDE（编辑一个挡板的交易）。支持 `/mock/ide/:id` 按 id 直达。
  'mock.ide': lazy(() => import('./MockScriptIde')),
  // 旧路径 `/mock/ide`（无 id）重定向到列表页——现在「进 IDE」必须先选一个挡板
  'mock.ide.legacy': lazy(() => import('./MockRedirect')),
} satisfies PluginPages
