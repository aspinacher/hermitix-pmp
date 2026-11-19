import { Navigate } from 'react-router-dom'

/**
 * 旧路径 `/mock/ide`（无实例 id）→ `/mock`（挡板管理列表页）（S-225）。
 *
 * <p><b>为什么改向</b>：S-225 起 IDE 是「**一个**挡板的编辑器」，路径是 `/mock/ide/:id`。
 * 旧的 `/mock/ide`（不带 id）没有「要编辑哪个挡板」的上下文——原先靠 IDE 里的实例下拉选，
 * 而那个下拉正是「挡板多的时候不好用」的根源（一条没有搜索、不能筛的长名单）。
 * 故旧路径**导到列表页**：先在列表里找到要编辑的那个，再点进去。</p>
 *
 * <p>平台没有通用路由重定向机制，故用一个「空页」当跳板（同 {@code OpsResourcesRedirect}）。</p>
 */
export default function MockRedirect() {
  return <Navigate to="/mock" replace />
}
