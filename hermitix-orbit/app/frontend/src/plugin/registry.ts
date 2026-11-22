import type { PluginPageComponent, PluginPages } from '@hermitix-orbit/plugin-ui'
import manifest from 'virtual:hermitix-orbit-plugin-manifest'

/**
 * 插件页面注册表——**构建期清单 + 运行期按需加载**（S-232 P1 / T-18 P1）。
 *
 * <p>每个插件前端在自己的 `src/pages.ts` 里默认导出「路由 key → 页面组件」；这里用
 * `import.meta.glob`（**非 eager**）把每个插件的表编译成独立 chunk，运行期按
 * `virtual:hermitix-orbit-plugin-manifest`（构建期生成的 key → 插件索引）定位后动态加载。
 * 因此：</p>
 *
 * <ul>
 *   <li>每插件一份 pages chunk——P2「随 jar 分发」按 manifest 打包的契约面；</li>
 *   <li>页面组件仍由 `lazy()` 声明，每个页面继续是独立 chunk、按路由加载；</li>
 *   <li>react / antd 等共享依赖仍在同一次构建里（单实例由构造保证，无需 import map）——
 *       完全独立的按插件重建是后续切片，需要浏览器级验证配合。</li>
 * </ul>
 *
 * <p>路径说明：本文件在 `app/frontend/src/plugin/`，上溯四级即仓库根，故 glob 以
 * `../../../../app/modules/` 开头（Vite 允许 glob 到 root 之外，开发态由 `server.fs.allow` 放行）。
 * 该前缀与 vite.config.ts 的 `PLUGIN_GLOB_PREFIX` 是同一件事的两处字面量——改路径必须同步。级数推演与两窗实测矛盾（主检出 7 级产 29 chunk、worktree 6 级 0 chunk）——**归因交任务5 实证**</p>
 */
const loaders = import.meta.glob<{ default: PluginPages }>(
  '../../../../app/modules/*/frontend/src/pages.ts',
)

/**
 * glob key → 插件 id：**按尾部路径正则提取**（不做整串全等——glob key 的规范化形态与字面
 * pattern 不同，S-259）。规范化形态随打包器而异：rolldown-vite 把 key 规范成
 * `../../../modules/<id>/frontend/src/pages.ts`（旧 vite 是含 `plugins` 段的形态）——
 * 两种形态的**尾部都是 `<id>/frontend/src/pages.ts`**，故只锚尾部提取插件 id。
 * （实测教训：此前正则要求路径含 `plugins/` 段，rolldown 升级后 key 变形 ⇒
 * loaderByPlugin 全空 ⇒ 全部插件页面渲染「未随本次构建打包」占位。） */
const loaderByPlugin = new Map<string, () => Promise<{ default: PluginPages }>>()
for (const [globPath, loader] of Object.entries(loaders)) {
  const m = globPath.match(/([A-Za-z0-9_.\-]+)\/frontend\/src\/pages\.ts$/)
  if (m) {
    loaderByPlugin.set(m[1], loader)
  }
}

/** 路由 key → 所在插件（构建期清单；跨插件 key 冲突与原 eager `Object.assign` 同为后者覆盖，护栏在 Go 门禁） */
const byKey = new Map<string, string>()
for (const [pluginId, entry] of Object.entries(manifest)) {
  for (const key of entry.keys) {
    byKey.set(key, pluginId)
  }
}

/**
 * 解析路由 key 对应的页面组件（**异步**——按清单动态加载插件 chunk）。
 *
 * <p>返回 `undefined` 说明**该路由的前端没随本次构建打包**——典型情形是插件在运行期被装上，
 * 但它的前端源码不在本次构建的 `app/modules/` 里。界面会给一条明确提示，而不是白屏。</p>
 */
export async function resolvePluginPage(key: string): Promise<PluginPageComponent | undefined> {
  const pluginId = byKey.get(key)
  const loader = pluginId ? loaderByPlugin.get(pluginId) : undefined
  if (!loader) {
    return undefined
  }
  const module = await loader()
  return module.default[key]
}
