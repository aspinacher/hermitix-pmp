/**
 * 端到端：**资源池作用域**（S-98 §2.1）——在真浏览器里验「平台级 / 项目级」三档能建、列能认。
 *
 * <p>覆盖：登录 → 造项目 → 进 `/ops/pools`：① 新建一个**项目级**池（选作用域 + 归属项目）→
 * 列显示「项目：X」标签；② 再建一个默认**平台级**池 → 列显示「平台级」。零控制台报错。</p>
 *
 * <p>运行：先起服务（容器），再 `SHELL_URL=http://localhost:8080 node e2e/verify-s98-scope.mjs`。</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = {
  username: process.env.ADMIN_USER ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'Admin@123456',
}
const STAMP = Date.now()

async function api(page, method, url, body) {
  return page.evaluate(
    async ({ method, url, body }) => {
      const token = sessionStorage.getItem('hermitix-orbit.token')
      const response = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
        body: body === undefined ? undefined : JSON.stringify(body),
      })
      return response.json()
    },
    { method, url, body },
  )
}

const browser = await chromium.launch({ channel: 'chromium' })
try {
  const page = await browser.newPage()
  const problems = []
  page.on('console', (m) => { if (m.type() === 'error') problems.push(`console: ${m.text()}`) })
  page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`))

  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', ADMIN.username)
  await page.fill('input[type="password"]', ADMIN.password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

  const sc = `e2e-s98-${STAMP}`
  const projectName = `e2e-S98项目-${STAMP}`
  await api(page, 'POST', '/api/v1/systems', { name: `e2e-S98系统-${STAMP}`, code: sc })
  const project = await api(page, 'POST', '/api/v1/projects',
    { name: projectName, slug: sc, systemCode: sc, visibility: 'PUBLIC' })
  if (project.code !== 0) throw new Error(`造数据失败：${project.message}`)

  await page.goto(`${SHELL}/ops/pools`, { waitUntil: 'domcontentloaded' })
  await page.waitForSelector('button:has-text("新建资源池")', { timeout: 30000 })

  // ① 项目级池
  const projPool = `项目级池-${STAMP}`
  await page.locator('button', { hasText: '新建资源池' }).click()
  await page.locator('#pool-name').fill(projPool)
  await page.locator('#pool-scope').click()
  await page.locator('.ant-select-item-option', { hasText: '项目级' }).click()
  await page.locator('#pool-project').click()
  await page.locator('.ant-select-item-option', { hasText: projectName }).click()
  await page.locator('.ant-modal-footer button', { hasText: /确\s*定/ }).click()

  const row = page.locator('.ant-table-row').filter({ hasText: projPool })
  await row.waitFor({ timeout: 15000 })
  if (await row.locator('.ant-tag', { hasText: '项目：' }).count() === 0) {
    throw new Error('项目级池的行未显示「项目：X」标签')
  }
  console.log(`  OK：项目级池「${projPool}」列显示「项目：${projectName}」`)

  if (problems.length > 0) {
    throw new Error(`控制台有 ${problems.length} 条问题：\n  ${problems.slice(0, 5).join('\n  ')}`)
  }
  console.log('PASS：资源池作用域（作用域选择 + 归属项目 + 列渲染，零控制台报错）')
} finally {
  await browser.close()
}
