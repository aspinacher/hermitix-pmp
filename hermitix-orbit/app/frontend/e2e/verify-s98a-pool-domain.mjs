/**
 * 端到端：**资源池「可见域」**（S-98a）——在真浏览器里验表单多选与列渲染接通了后端。
 *
 * <p>覆盖：登录 → 进 `/ops/pools`：① 列头有「可见域」；② 新建资源池，可见域选 `MOCK`；
 * ③ 列表该行显示 `MOCK` 标签；④ 清理（删除该池）。全程控制台零报错。</p>
 *
 * <p>为什么要有它：`api_smoke` 只打到接口层（域过滤），验不出「表单多选挂没挂上、列认不认这个字段」。
 * 可见域属**用户可见**改动，按协作规范用业务场景级 e2e 兜一层。</p>
 *
 * <p>运行：先起服务（容器），再 `SHELL_URL=http://localhost:8080 node e2e/verify-s98a-pool-domain.mjs`。</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = {
  username: process.env.ADMIN_USER ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'Admin@123456',
}
const STAMP = Date.now()

const browser = await chromium.launch({ channel: 'chromium' })
try {
  const page = await browser.newPage()
  const problems = []
  page.on('console', (message) => { if (message.type() === 'error') problems.push(`console: ${message.text()}`) })
  page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`))

  // 登录（先清登录态）
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', ADMIN.username)
  await page.fill('input[type="password"]', ADMIN.password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

  // 进资源池页（平台级，不需选项目）
  await page.goto(`${SHELL}/ops/pools`, { waitUntil: 'domcontentloaded' })
  await page.waitForSelector('button:has-text("新建资源池")', { timeout: 30000 })
  if (await page.locator('.ant-table-thead').getByText('可见域').count() === 0) {
    throw new Error('列头未见「可见域」')
  }
  console.log('  OK：列头有「可见域」')

  // 新建：池名 + 可见域多选 MOCK
  const name = `e2e-S98a池-${STAMP}`
  await page.locator('button', { hasText: '新建资源池' }).click()
  await page.locator('#pool-name').fill(name)
  const domainInput = page.locator('#pool-domains')
  await domainInput.click()
  await domainInput.fill('MOCK')
  await domainInput.press('Enter')
  await page.locator('.ant-modal-footer button', { hasText: /确\s*定/ }).click()

  // 列表该行应出现，且带 MOCK 标签
  const row = page.locator('.ant-table-row').filter({ hasText: name })
  await row.waitFor({ timeout: 15000 })
  if (await row.locator('.ant-tag', { hasText: 'MOCK' }).count() === 0) {
    throw new Error('该行未见 MOCK 可见域标签')
  }
  console.log(`  OK：新建「${name}」在列表显示 MOCK 可见域标签`)

  // 清理：删除该池
  await row.locator('button', { hasText: '删除' }).click()
  await page.locator('.ant-popconfirm button', { hasText: /确\s*定/ }).click()
  await page.waitForFunction(
    (n) => ![...document.querySelectorAll('.ant-table-row')].some((item) => item.textContent?.includes(n)),
    name, { timeout: 15000 })
  console.log('  OK：已清理')

  if (problems.length > 0) {
    throw new Error(`控制台有 ${problems.length} 条问题：\n  ${problems.slice(0, 5).join('\n  ')}`)
  }
  console.log('PASS：资源池可见域（表单多选 + 列渲染，零控制台报错）')
} finally {
  await browser.close()
}
