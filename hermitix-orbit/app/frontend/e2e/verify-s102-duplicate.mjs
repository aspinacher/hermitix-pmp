/**
 * 端到端：**性能场景复制**（S-102）——在真浏览器里点「复制」，验新场景出现。
 *
 * <p>覆盖：登录 → 造项目 + 一个场景 → 进 `/perf`：点该行的「复制」→ 列表出现「… 副本」。
 * 零控制台报错。</p>
 *
 * <p>运行：先起服务（容器），再 `SHELL_URL=http://localhost:8080 node e2e/verify-s102-duplicate.mjs`。</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()

async function api(page, method, url, body) {
  return page.evaluate(
    async ({ method, url, body }) => {
      const token = sessionStorage.getItem('hermitix-orbit.token')
      const response = await fetch(url, {
        method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: `Bearer ${token}` } : {}) },
        body: body === undefined ? undefined : JSON.stringify(body),
      })
      return response.json()
    }, { method, url, body })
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

  const sc = `e2e-s102-${STAMP}`
  await api(page, 'POST', '/api/v1/systems', { name: `e2e-S102系统-${STAMP}`, code: sc })
  const project = await api(page, 'POST', '/api/v1/projects', { name: `e2e-S102项目-${STAMP}`, slug: sc, systemCode: sc, visibility: 'PUBLIC' })
  if (project.code !== 0) throw new Error(`造数据失败：${project.message}`)
  const ws = { id: project.data.id, slug: sc, name: `e2e-S102项目-${STAMP}`, visibility: 'PUBLIC', systemId: project.data.id }
  await page.evaluate(({ ws }) => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project: ws, workType: 'performance' })), { ws })

  const name = `e2e-S102场景-${STAMP}`
  const created = await api(page, 'POST', `/api/v1/projects/${sc}/performance/scenarios`, { name })
  if (created.code !== 0) throw new Error(`建场景失败：${created.message}`)

  await page.goto(`${SHELL}/perf`, { waitUntil: 'domcontentloaded' })
  const row = page.locator('.ant-table-row').filter({ hasText: name })
  await row.waitFor({ timeout: 30000 })
  await row.locator('button', { hasText: /复\s*制/ }).click()
  await page.waitForSelector(`text=${name} 副本`, { timeout: 20000 })
  console.log(`  OK：复制出「${name} 副本」`)

  if (problems.length > 0) {
    throw new Error(`控制台有 ${problems.length} 条问题：\n  ${problems.slice(0, 5).join('\n  ')}`)
  }
  console.log('PASS：性能场景复制（按钮 + 新行出现，零控制台报错）')
} finally {
  await browser.close()
}
