/**
 * 插件管理页的**能力面显隐**（三分支共用前端的关键行为）。
 *
 * <p>插件管理页右上三个入口——重新扫描 / 插件市场 / 上传安装——不是无条件渲染的，而是按后端
 * 在 `GET /api/v1/system/info` 下发的 `pluginCaps` 逐位开关。原因：三分支（Java / Go / Rust）
 * 共用这一份前端，而插件机制不同——Java 的插件是可热装载的 jar，三项都成立；Go / Rust 的插件
 * 编译进二进制，三项都该关（那里的 `reload` 能调通但扫不出新插件）。前端若按分支硬编码，
 * 三份代码从此各走各的；若不判能力，Go / Rust 上点下去就是报错。</p>
 *
 * <p><b>为什么值得单独立一个 e2e</b>：这是「后端下发 → 前端按位渲染」两段链路，任一段断了界面
 * 都**看不出异常**（JSON 里有字段不等于按钮挂上了；按钮在也不等于它对应对了能力位）。
 * 塌掉的方式还很安静——比如哪天有人把 `canUpload = caps?.upload === true` 简化成
 * `Boolean(caps)`，真实 caps 下三个按钮照旧全在，只有 Go / Rust 分支会突然多出三个点了报错的
 * 按钮，而那个分支的界面不在这个仓库的 CI 里跑。</p>
 *
 * <p>做法是用 Playwright **拦截** `system/info` 改写 `pluginCaps`，不必真去起一个 Go/Rust 后端
 * 就能覆盖它们的形状。三个用例：正向（真实 caps）、全 false（都該消失）、混合（只 market——
 * 专破「全有全无」式实现）。</p>
 *
 * <p>运行：`SHELL_URL=http://localhost:8080 node e2e/plugin-caps.mjs`
 * （需服务已起、且已有一个可登录的账号；账号从 `E2E_USER` / `E2E_PASSWORD` 取，默认取本文件里的演示账号）</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:5173'
const USER = { username: process.env.E2E_USER ?? 'admin', password: process.env.E2E_PASSWORD ?? 'Admin@123456' }

/** 三个入口：界面文案 → 它对应的能力位。 */
const ENTRIES = [
  { label: '重新扫描', cap: 'rescan' },
  { label: '插件市场', cap: 'market' },
  { label: '上传安装', cap: 'upload' },
]

const problems = []
const browser = await chromium.launch({ channel: 'chromium' })
try {
  /** 登录并打开插件管理页；可先挂一个 system/info 改写器。 */
  async function openPluginPage(rewriteCaps) {
    const page = await browser.newPage()
    page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`))
    page.on('console', (message) => {
      if (message.type() === 'error' && !(message.location()?.url ?? '').includes('/api/v1/me/')) {
        problems.push(`console: ${message.text()}`)
      }
    })
    if (rewriteCaps) {
      await page.route('**/api/v1/system/info', async (route) => {
        const response = await route.fetch()
        const body = await response.json()
        if (body?.data) {
          body.data.pluginCaps = rewriteCaps
        }
        await route.fulfill({ response, json: body })
      })
    }
    await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
    await page.fill('input[autocomplete="username"]', USER.username)
    await page.fill('input[type="password"]', USER.password)
    await page.click('button[type="submit"]')
    await page.waitForSelector('text=插件管理', { timeout: 20000 }).catch(() => null)
    await page.goto(`${SHELL}/settings/plugins`, { waitUntil: 'networkidle' })
    await page.waitForTimeout(1200)
    return page
  }

  /** 页面上出现了哪些入口（按文案）。 */
  async function shownEntries(page) {
    const texts = await page.$$eval('button', (nodes) => nodes.map((n) => (n.textContent ?? '').trim()))
    return new Set(ENTRIES.filter((entry) => texts.some((t) => t.includes(entry.label))).map((e) => e.cap))
  }

  // ── 正向：按后端真实下发的 caps 渲染 ──
  const realPage = await openPluginPage()
  const realCaps = await realPage.evaluate(async () => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const response = await fetch('/api/v1/system/info', {
      headers: { Authorization: `Bearer ${token}` },
    })
    return (await response.json())?.data?.pluginCaps
  })
  if (!realCaps) {
    throw new Error('system/info 未下发 pluginCaps——能力面契约断了，前端会静默隐藏全部入口')
  }
  const shown = await shownEntries(realPage)
  for (const entry of ENTRIES) {
    const want = realCaps[entry.cap] === true
    const got = shown.has(entry.cap)
    console.log(`  ${got === want ? 'OK  ' : 'FAIL'}  「${entry.label}」 显示=${got} 期望=${want}（${entry.cap}=${realCaps[entry.cap]}）`)
    if (got !== want) {
      problems.push(`真实 caps 下「${entry.label}」显示=${got}，期望=${want}`)
    }
  }

  // ── 反向：三项全 false → 三个入口连弹窗都不该出现（Go / Rust 分支的形状）──
  const nonePage = await openPluginPage({ upload: false, market: false, rescan: false })
  const noneShown = await shownEntries(nonePage)
  console.log(`  ${noneShown.size === 0 ? 'OK  ' : 'FAIL'}  caps 全 false 时无入口（实际保留了 ${[...noneShown].join('/') || '无'}）`)
  if (noneShown.size > 0) {
    problems.push(`caps 全 false 时仍显示入口：${[...noneShown].join('/')}`)
  }

  // ── 混合：只 market —— 专破「全有全无」式实现（把 caps 当布尔用就会在这里露馅）──
  const mixedPage = await openPluginPage({ upload: false, market: true, rescan: false })
  const mixedShown = await shownEntries(mixedPage)
  const mixedOk = mixedShown.size === 1 && mixedShown.has('market')
  console.log(`  ${mixedOk ? 'OK  ' : 'FAIL'}  仅 market=true 时只显示插件市场（实际 ${[...mixedShown].join('/') || '无'}）`)
  if (!mixedOk) {
    problems.push(`混合 caps 渲染错：期望只有 market，实际 ${[...mixedShown].join('/') || '无'}`)
  }
} finally {
  await browser.close()
}

console.log(`=== 问题：${problems.length} 条 ===`)
problems.forEach((item) => console.log(`  ${item}`))
if (problems.length > 0) {
  process.exitCode = 1
}
