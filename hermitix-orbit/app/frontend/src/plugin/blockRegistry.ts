import type { PluginPageComponent } from '@hermitix-orbit/plugin-ui'

/**
 * **插件块的注册表**——构建期的「组件注册」（S-232 P4）。
 *
 * <p><b>块 = 页面组装的基本元素</b>：一个可复用的界面单元（列表 / 表单 / 详情 / 图表 / 树…），
 * 由插件提供，页面**配置**引用它并决定「摆成什么样」。</p>
 *
 * <p>与页面注册表（{@code ./registry}）**同一套机制**：插件在自己的 {@code blocks.ts} 里
 * 默认导出「块 key → 组件」，宿主在编译期用 {@code import.meta.glob} 收进来合并成一张总表。</p>
 *
 * <p><b>为什么与页面注册表分开</b>：页面的 key 是**路由标识**（后端下发路由时按它找组件），
 * 块的 key 是**配置引用标识**（页面配置按它找组件）。两者生命周期不同——页面跟着路由走，
 * 块跟着版面走。分两张表，权限过滤、错误提示都能各说各话。</p>
 */
const modules = import.meta.glob<{ default: PluginBlocks }>(
  '../../../../app/modules/*/frontend/src/blocks.ts',
  { eager: true },
)

/** 块 key → 块组件（各插件的注册表合并结果，构建期即已确定） */
export const pluginBlocks: PluginBlocks = Object.assign(
  {},
  ...Object.values(modules).map((module) => module.default),
)

/**
 * 取块 key 对应的组件。
 *
 * <p>返回 {@code undefined} 说明**该块的前端没随本次构建打包**——典型情形是插件在运行期被装上，
 * 但它的前端源码不在本次构建的 {@code app/modules/} 里。界面要给一条明确提示，而不是白屏。</p>
 */
export function resolvePluginBlock(key: string): PluginPageComponent | undefined {
  return pluginBlocks[key]
}

/** 一个插件的块注册表：块 key → 组件。 */
export type PluginBlocks = Record<string, PluginPageComponent>
