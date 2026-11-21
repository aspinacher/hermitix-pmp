import { lazy } from 'react'
import type { PluginPages } from '@hermitix-orbit/plugin-ui'

/**
 * 运维中心插件的页面注册表（key 对应 plugin.json 的 frontend.routes[].key）。
 *
 * 以**编排**为主线的几个入口：
 *   - 编排：把动作库里的命令按序发到设备上执行，看每次运行的逐步结果
 *   - 动作库：可复用的命令模板（命令 / 部署 / 环境检查）
 *   - 设备资源：设备类型 / 设备 / 设备资源池 三页签（S-189 落地 S-186 方案）
 *
 * **制品不再是一份**（S-226）：运维中心的「制品」与「制品库」合并成一个功能点，
 * 统一走制品库插件的 `/artifacts`（完整实现：上传 / 删除 / 分类目录 / 主从布局）。
 * ops 侧只留一条**重定向**（`/ops/resources` → `/artifacts`），给旧书签与深链用。
 */
export default {
  'ops.pipelines': lazy(() => import('./OpsPipelines')),
  'ops.devices': lazy(() => import('./OpsDevices')),
  'ops.actions': lazy(() => import('./OpsActions')),
  'ops.resources': lazy(() => import('./OpsResourcesRedirect')),
  'ops.browser': lazy(() => import('./OpsResourceBrowser')),
} satisfies PluginPages
