import { Navigate } from 'react-router-dom'

/**
 * `/ops/resources` 旧路径 → `/artifacts`（S-226）。
 *
 * <p>运维中心的「制品」与「制品库」**合并成一个功能点**（用户 2026-11-08：
 * 「运维中心的制品应该与制品库合并为同一个功能点」）。合并方向是
 * 「**残缺的并入完整的**」——ops 侧那份是**只读残缺副本**（能看能下载，
 * 不能上传、不能删除、没有分类视角），制品库插件那份才完整。</p>
 *
 * <p>本组件只为**旧书签 / 深链**不 404——平台没有通用路由重定向机制，
 * 故用一个「空页」当跳板（同 {@link ../mock/MockRedirect} 的做法）。</p>
 */
export default function OpsResourcesRedirect() {
  return <Navigate to="/artifacts" replace />
}
