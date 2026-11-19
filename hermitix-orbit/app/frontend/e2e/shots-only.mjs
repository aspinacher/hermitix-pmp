/**
 * S-253：布局评审专用的「只截图」脚本。
 *
 * <p>与 shell-smoke 的差异：**不跑功能断言**——每页只轻校验「非 404 + 控制台零 error」
 * 然后截图。布局评审（08_布局方案 十套）要的是全页面截图，功能断言失败中断会让
 * 后续页面截不到。路由清单与 shell-smoke 同源（e2e/routes.mjs 实时取，防漂移）。</p>
 *
 * <p>只读：工作空间**复用既有项目**（取项目列表第一个），不写入任何数据。</p>
 *
 * <p>运行：SHELL_URL=http://localhost:8080 node e2e/shots-only.mjs</p>
 */
import { chromium } from 'playwright'
import * as path from 'node:path'
import { capture, prepareShotDirs, archiveShots, VIEWPORTS, latestDir as LATEST_DIR } from './shots.mjs'
import { fetchRoutes } from './routes.mjs'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:5173'
const ADMIN = {
  username: process.env.ADMIN_USER ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'Admin@123456',
}

const browser = await chromium.launch({ channel: 'chromium' })
try {
  prepareShotDirs()
  const records = []
  let index = 0
  const problems = []

  const page = await browser.newPage()
  // 当前页标记：500/404 要能定位到「哪一页」（布局评审的问题按页处置）
  page.on('console', (m) => {
    if (m.type() === 'error' && !/Failed to load resource.*(401|403)/.test(m.text())) {
      problems.push('console [' + currentLabel + ']: ' + m.text())
    }
  })
  page.on('pageerror', (e) => problems.push('pageerror [' + currentLabel + ']: ' + e.message))
  page.on('response', (r) => {
    if (r.status() >= 500 || (r.status() === 404 && !/\.(png|jpg|svg|ico|woff2?)($|\?)/.test(r.url()))) {
      problems.push('http ' + r.status() + ' [' + currentLabel + ']: ' + r.url())
    }
  })

  let currentLabel = 'login'
  // 登录（管理员）
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', ADMIN.username)
  await page.fill('input[type="password"]', ADMIN.password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

  // 只读复用既有项目做工作空间（截图带真实数据；不写入）
  const projects = await page.evaluate(async () => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const res = await fetch('/api/v1/projects?pageSize=1', {
      headers: token ? { Authorization: 'Bearer ' + token } : {},
    })
    return res.json()
  })
  const first = (projects.data?.list ?? projects.data ?? [])[0]
  if (first?.slug) {
    await page.evaluate((ws) => {
      localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({
        project: { slug: ws.slug, name: ws.slug, visibility: 'PUBLIC', systemId: ws.systemId },
        workType: 'functional',
      }))
    }, { slug: first.slug, systemId: first.id ?? first.slug })
    console.log('工作空间：复用既有项目 ' + first.slug + '（只读）')
  } else {
    console.log('工作空间：无既有项目，按未选工作空间截图')
  }

  // 路由清单（与 shell-smoke 同源）
  const { routes, listRoutes } = await fetchRoutes(page)
  console.log('路由 ' + routes.length + ' 条（列表页 ' + listRoutes.length + ' 条）')

  async function shot(p, label) {
    currentLabel = label
    await p.goto(SHELL + label, { waitUntil: 'domcontentloaded' })
    await p.waitForLoadState('networkidle', { timeout: 5000 }).catch(() => {})
    await p.waitForTimeout(800)
    const body = (await p.textContent('body')).replace(/\s+/g, ' ')
    if (body.includes('页面不存在')) {
      problems.push('404: ' + label)
      console.log('  ' + label + ' 页面不存在 ✗')
      return
    }
    // S-258:未进构建产物的插件页面渲染占位——只读截图抓得到它,轻校验此前漏了这信号
    if (body.includes('页面未随本次构建打包')) {
      const routeKey = (body.match(/（([a-z.-]+)）由插件/) ?? [])[1] ?? '?'
      problems.push('not-packed: ' + label + ' (' + routeKey + ')')
      console.log('  ' + label + ' 未随本次构建打包 ✗（' + routeKey + '）')
    }
    await capture(p, String(index++).padStart(2, '0') + '-' + label.replace(/[^a-zA-Z0-9一-龥]+/g, '-') + '.png',
      { path: label, viewport: p.viewportSize()?.width ?? VIEWPORTS.desktop.width, title: 'shots-only' }, records)
    console.log('  ' + label + ' OK')
  }

  // 首页 + 插件列表页 + 宿主内置页（布局评审要全页面）
  await shot(page, '/')
  for (const r of listRoutes) await shot(page, r.path)
  for (const p of ['/pm', '/phases', '/docs', '/board', '/wall', '/agenda', '/plans', '/projects',
    '/settings/config', '/settings/login', '/settings/plugins', '/settings/layout',
    '/settings/system', '/settings/topology', '/settings/apis', '/composed']) {
    await shot(page, p)
  }

  console.log('=== 截图 ' + index + ' 页；问题 ' + problems.length + ' 条 ===')
  problems.slice(0, 8).forEach((x) => console.log('  ' + x.slice(0, 220)))
  if (problems.length > 0) process.exitCode = 1
  const { history } = archiveShots(records)
  console.log('latest: ' + path.relative(process.cwd(), LATEST_DIR) + '（history: ' + path.relative(process.cwd(), history) + '）')
} finally {
  await browser.close()
}
