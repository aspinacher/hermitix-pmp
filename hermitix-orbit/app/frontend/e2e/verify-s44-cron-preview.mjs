/**
 * 端到端：**cron 实时预览**（S-44）——在真浏览器里验计划详情的 Cron 输入框边填边验。
 *
 * <p>覆盖：登录 → 造项目 + 计划 → 进计划详情 → 编辑：填**合法** cron → 出「接下来 5 次」；
 * 填**非法** cron → 出「Cron 表达式无效」。全程控制台零报错。</p>
 *
 * <p>为什么要有它：S-44 的卖点就是「写错当场红字，不再静默返 false」——属**用户可见**交互，
 * `api_smoke` 只打到接口层，验不出输入框挂没挂上。按协作规范用业务场景级 e2e 兜一层。</p>
 *
 * <p>运行：先起服务（容器），再 `SHELL_URL=http://localhost:8080 node e2e/verify-s44-cron-preview.mjs`。</p>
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
        headers: {
          'Content-Type': 'application/json',
          ...(token ? { Authorization: `Bearer ${token}` } : {}),
        },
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
  page.on('console', (message) => { if (message.type() === 'error') problems.push(`console: ${message.text()}`) })
  page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`))

  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', ADMIN.username)
  await page.fill('input[type="password"]', ADMIN.password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

  const systemCode = `e2e-s44-sys-${STAMP}`
  await api(page, 'POST', '/api/v1/systems', { name: `e2e-S44系统-${STAMP}`, code: systemCode })
  const slug = `e2e-s44-${STAMP}`
  const project = await api(page, 'POST', '/api/v1/projects', {
    name: `e2e-S44项目-${STAMP}`, slug, systemCode, visibility: 'PUBLIC',
  })
  if (project.code !== 0) throw new Error(`造数据失败（项目）：${project.message}`)
  const workspace = { id: project.data.id, slug, name: `e2e-S44项目-${STAMP}`, visibility: 'PUBLIC', systemId: project.data.id }
  await page.evaluate(
    ({ workspace }) => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project: workspace, workType: 'functional' })),
    { workspace },
  )
  const base = `/api/v1/projects/${slug}/functional`
  const plan = await api(page, 'POST', `${base}/plans`, { name: `e2e-S44计划-${STAMP}` })
  if (plan.code !== 0) throw new Error(`建计划失败：${plan.message}`)

  await page.goto(`${SHELL}/plans/${plan.data.id}`, { waitUntil: 'domcontentloaded' })
  await page.locator('button', { hasText: /编\s*辑/ }).first().click()
  const cron = page.locator('#cronExpression')
  await cron.waitFor({ timeout: 15000 })

  // 合法 cron → 出「接下来 5 次」
  await cron.fill('0 0 2 * * ?')
  await page.waitForSelector('text=接下来 5 次', { timeout: 15000 })
  console.log('  OK：合法 cron 显示「接下来 5 次」')

  // 非法 cron → 出「Cron 表达式无效」
  await cron.fill('这不是 cron')
  await page.waitForSelector('text=Cron 表达式无效', { timeout: 15000 })
  console.log('  OK：非法 cron 当场红字')

  if (problems.length > 0) {
    throw new Error(`控制台有 ${problems.length} 条问题：\n  ${problems.slice(0, 5).join('\n  ')}`)
  }
  console.log('PASS：cron 实时预览（边填边验，零控制台报错）')
} finally {
  await browser.close()
}
