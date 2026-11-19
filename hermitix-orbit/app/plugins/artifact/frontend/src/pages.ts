import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/**
 * 路由 key → 页面组件（宿主构建期按清单里的 key 取用）。
 *
 * <p>只有一页「制品库」——本插件只管一件事：把「可下发到目标机的包」登记成可下发的行。
 * 上传 / 下载 / 删除都在这一页里，没有第二页。</p>
 */
const pages: PluginPages = {
  'artifact.list': lazy(() => import('./Artifacts')),
}

export default pages
