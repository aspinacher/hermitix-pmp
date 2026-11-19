/**
 * 路由清单（S-253）：shell-smoke 与 shots-only **共用一处**——清单从后端实时取
 * （GET /api/v1/plugins/frontends），不在脚本里写死，启停插件后不必改测试。
 */
export async function fetchRoutes(page) {
  const manifest = await page.evaluate(async () => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const res = await fetch('/api/v1/plugins/frontends', {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
    })
    return res.json()
  })
  const routes = (manifest.data ?? []).flatMap((plugin) => plugin.routes ?? [])
  const isListRoute = (route) => !route.path.includes(':')
  // 非表格形状的页面（看板/画布/甘特/月历/知识/诊断）单独断言，不进「打开即应出表格」的循环
  const listRoutes = routes.filter((r) => isListRoute(r)
    && !['/board', '/wall', '/plans', '/agenda', '/knowledge', '/diagnosis'].includes(r.path))
  return { routes, listRoutes }
}
