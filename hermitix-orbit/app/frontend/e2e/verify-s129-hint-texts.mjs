/**
 * S-129 提示文本可配置 · e2e（22 册 §七 A5 + A6 导出）。
 *
 * <p>链路：管理员在「提示文本」配置页给 `case.list`（用例列表页的 ⓘ 概念提示）写覆盖 →
 * **本会话即时生效**（SPA 内切到用例列表页，悬停 ⓘ 见新文案）→ **整页刷新仍生效**
 * （bundle 重拉，验证持久化 + refetch 路径）→ **切 en-US 不串台**（zh-CN 覆盖对 en-US 不生效，
 * 回落内置）→ 切回 zh-CN 覆盖又生效 → **恢复默认**回落内置 → 导出 JSON 合法。</p>
 *
 * <p>偏离说明：22 册 A5 示例页是 `board.view`，但看板页当前未渲染 ConceptHint（CONCEPTS
 * 有键、页面无 ⓘ）——改用已接线的 `case.list`（用例列表页，PageTitle topic 同机制），
 * 机制与断言等价。</p>
 *
 * <p>运行：SHELL_URL=http://localhost:8080 node e2e/verify-s129-hint-texts.mjs</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:5173'
const ADMIN = {
  username: process.env.ADMIN_USER ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'Admin@123456',
}
const STAMP = Date.now()
const OVERRIDE = `e2e 覆盖文案 S129（${STAMP}）：用例库按此提示语展示。`
const KEY = 'case.list'

const browser = await chromium.launch({ channel: 'chromium' })
const problems = []
try {
  const page = await browser.newPage()
  page.on('pageerror', (e) => problems.push('pageerror: ' + e.message))
  page.on('console', (m) => {
    if (m.type() === 'error' && !/Failed to load resource.*(401|403|404)/.test(m.text())) {
      problems.push('console: ' + m.text())
    }
  })

  // 登录 + 设工作空间（functional，菜单里才有「功能用例」）
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', ADMIN.username)
  await page.fill('input[type="password"]', ADMIN.password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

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
  }

  /** 悬停某容器的 ⓘ 图标，回出弹层文本（ConceptHint：Popover hover/click）。 */
  async function hintPopoverText(scope) {
    const icon = scope.locator('[aria-label="使用说明"]')
    await icon.hover()
    const popover = page.locator('.ant-popover:not(.ant-popover-hidden)').last()
    await popover.waitFor({ state: 'visible', timeout: 8000 })
    return (await popover.innerText()).trim()
  }

  // ── ① 配置页：给 case.list 写覆盖 ──
  await page.goto(SHELL + '/settings/text-overrides', { waitUntil: 'domcontentloaded' })
  await page.waitForSelector('text=提示文本', { timeout: 30000 })
  await page.getByPlaceholder('键 / 默认 / 覆盖 值检索').fill(KEY)
  const row = page.locator('tr', { hasText: KEY }).first()
  await row.locator('button:has-text("编辑")').click()
  const drawer = page.locator('.ant-drawer', { hasText: '编辑提示文本' })
  await drawer.locator('textarea').nth(1).fill(OVERRIDE)
  await drawer.locator('button:has-text("保存")').click()
  await page.waitForSelector('text=已保存', { timeout: 15000 })
  console.log('① 覆盖已保存：' + KEY)

  // ── ② 本会话即时生效（SPA 内路由切换，不整页刷新——覆盖 store 直更路径）──
  // 注：React Router 监听 popstate；pushState 后手动派发 popstate 触发客户端导航
  //（菜单点击依赖工作空间挂载时序，e2e 里不稳——改用 history API，语义等价）。
  await page.evaluate((path) => {
    window.history.pushState({}, '', path)
    window.dispatchEvent(new PopStateEvent('popstate'))
  }, '/cases')
  await page.waitForSelector('text=用例列表', { timeout: 20000 })
  const card = page.locator('.ant-card').filter({ hasText: '用例列表' }).first()
  const immediate = await hintPopoverText(card)
  if (!immediate.includes(OVERRIDE)) {
    problems.push('本会话即时生效失败：弹层=「' + immediate.slice(0, 80) + '」')
  } else {
    console.log('② 本会话即时生效 ✓（覆盖文案已上弹层）')
  }

  // ── ③ 整页刷新仍生效（持久化 + bundle refetch）──
  await page.goto(SHELL + '/cases', { waitUntil: 'domcontentloaded' })
  await page.waitForSelector('text=用例列表', { timeout: 20000 })
  const card2 = page.locator('.ant-card').filter({ hasText: '用例列表' }).first()
  const afterReload = await hintPopoverText(card2)
  if (!afterReload.includes(OVERRIDE)) {
    problems.push('刷新后仍生效失败：弹层=「' + afterReload.slice(0, 80) + '」')
  } else {
    console.log('③ 刷新后仍生效 ✓（bundle refetch 拿到覆盖）')
  }

  // ── ④ 切 en-US 不串台（zh-CN 覆盖对 en-US 不生效 → 回落内置）──
  await page.click('text=管理员')
  await page.click('text=/界面语言/')
  await page.click('.ant-dropdown-menu :text("English")')
  await page.waitForTimeout(600)
  const card3 = page.locator('.ant-card').filter({ hasText: '用例列表' }).first()
  const enText = await hintPopoverText(card3)
  if (enText.includes(OVERRIDE) || !enText.includes('用例库')) {
    problems.push('en-US 串台：弹层=「' + enText.slice(0, 80) + '」')
  } else {
    console.log('④ 切 en-US 不串台 ✓（回落内置，未吃到 zh-CN 覆盖）')
  }

  // ── ⑤ 切回 zh-CN：覆盖又生效 ──
  await page.click('text=管理员')
  await page.click('text=/界面语言/')
  await page.click('.ant-dropdown-menu :text("简体中文")')
  await page.waitForTimeout(600)
  const card4 = page.locator('.ant-card').filter({ hasText: '用例列表' }).first()
  const backText = await hintPopoverText(card4)
  if (!backText.includes(OVERRIDE)) {
    problems.push('切回 zh-CN 覆盖未恢复：弹层=「' + backText.slice(0, 80) + '」')
  } else {
    console.log('⑤ 切回 zh-CN 覆盖恢复 ✓')
  }

  // ── ⑥ 恢复默认 → 回落内置 ──
  await page.goto(SHELL + '/settings/text-overrides', { waitUntil: 'domcontentloaded' })
  await page.getByPlaceholder('键 / 默认 / 覆盖 值检索').fill(KEY)
  const row2 = page.locator('tr', { hasText: KEY }).first()
  await row2.locator('button:has-text("恢复默认")').click()
  await page.click('.ant-popconfirm button:has-text("确 定")')
  await page.waitForSelector('text=已恢复默认', { timeout: 15000 })
  await page.goto(SHELL + '/cases', { waitUntil: 'domcontentloaded' })
  await page.waitForSelector('text=用例列表', { timeout: 20000 })
  const card5 = page.locator('.ant-card').filter({ hasText: '用例列表' }).first()
  const restored = await hintPopoverText(card5)
  if (restored.includes(OVERRIDE) || !restored.includes('用例库')) {
    problems.push('恢复默认失败：弹层=「' + restored.slice(0, 80) + '」')
  } else {
    console.log('⑥ 恢复默认 ✓（回落内置文案）')
  }

  // ── ⑦ A6：导出 JSON 合法（拦截下载，解析行结构）──
  await page.goto(SHELL + '/settings/text-overrides', { waitUntil: 'domcontentloaded' })
  await page.waitForSelector('text=提示文本', { timeout: 20000 })
  const exportJson = await page.evaluate(async () => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const res = await fetch('/api/v1/system/hint-texts/export', {
      headers: token ? { Authorization: 'Bearer ' + token } : {},
    })
    return res.json()
  })
  const rows = exportJson?.data?.rows
  if (!Array.isArray(rows) || rows.some((r) => !r.key || !r.locale)) {
    problems.push('导出形状不对：' + JSON.stringify(exportJson).slice(0, 120))
  } else {
    console.log('⑦ 导出 JSON 合法 ✓（' + rows.length + ' 行，含 key/locale）')
  }

  if (problems.length > 0) {
    console.error('=== S-129 e2e 失败 ===')
    for (const p of problems) console.error('  ' + p)
    process.exit(1)
  }
  console.log('=== S-129 e2e 全部通过 ===')
} finally {
  await browser.close()
}
