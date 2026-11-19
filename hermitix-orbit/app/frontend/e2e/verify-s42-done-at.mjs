/**
 * 端到端：**看板「完成时间」**（S-42）——在真浏览器里验 `done_at` 读链路通了、卡片认这个字段。
 *
 * <p>覆盖：登录 → 造项目 → （API）建两个阶段（Todo / Done）+ 一张卡 → 把卡拖进 Done → 进 `/board`：
 * 该卡片应显示 `✓ 完成时间` 标签。全程控制台零报错。</p>
 *
 * <p>为什么要有它：`done_at` 原**只写不读**（读链路不返回），前端无从判断完成时间。属**用户可见**改动，
 * 按协作规范用业务场景级 e2e 兜一层（`api_smoke` 只打到接口层）。</p>
 *
 * <p>运行：先起服务（容器），再 `SHELL_URL=http://localhost:8080 node e2e/verify-s42-done-at.mjs`。</p>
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

  // 专属系统 + 项目，工作空间切到「功能」
  const systemCode = `e2e-s42-sys-${STAMP}`
  await api(page, 'POST', '/api/v1/systems', { name: `e2e-S42系统-${STAMP}`, code: systemCode })
  const slug = `e2e-s42-${STAMP}`
  const project = await api(page, 'POST', '/api/v1/projects', {
    name: `e2e-S42项目-${STAMP}`, slug, systemCode, visibility: 'PUBLIC',
  })
  if (project.code !== 0) throw new Error(`造数据失败（项目）：${project.message}`)
  const workspace = { id: project.data.id, slug, name: `e2e-S42项目-${STAMP}`, visibility: 'PUBLIC', systemId: project.data.id }
  await page.evaluate(
    ({ workspace }) => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project: workspace, workType: 'functional' })),
    { workspace },
  )

  const base = `/api/v1/projects/${slug}/functional`
  const todoLane = await api(page, 'POST', `${base}/lanes`, { name: '待办' })
  const doneLane = await api(page, 'POST', `${base}/lanes`, { name: '已完成', isDone: true })
  if (todoLane.code !== 0 || doneLane.code !== 0) {
    throw new Error(`建阶段失败：${todoLane.message} / ${doneLane.message}`)
  }
  const title = `e2e-S42卡-${STAMP}`
  const todo = await api(page, 'POST', `${base}/todos`, { title, laneId: todoLane.data.id, priority: 'MEDIUM' })
  if (todo.code !== 0) throw new Error(`建卡失败：${todo.message}`)
  const created = await api(page, 'GET', `${base}/todos`)
  const row = (created.data.list ?? created.data).find((item) => item.id === todo.data.id)
  const moved = await api(page, 'PATCH', `${base}/todos/${todo.data.id}/move`, {
    laneId: doneLane.data.id, rank: 0, version: row.version,
  })
  if (moved.code !== 0) throw new Error(`拖入完成列失败：${moved.message}`)

  // 进看板：卡片应带「✓ 完成时间」标签
  await page.goto(`${SHELL}/board`, { waitUntil: 'domcontentloaded' })
  const card = page.locator('.ant-card, [class*=todo], li').filter({ hasText: title }).first()
  await card.waitFor({ timeout: 30000 })
  const cardText = await page.locator('body').innerText()
  if (!cardText.includes(title)) throw new Error('看板上未找到该卡片')
  const hasDoneTag = await page.locator('text=/✓\\s*\\d{4}-\\d{2}-\\d{2}/').count()
  if (hasDoneTag === 0) throw new Error('完成卡片上未见 ✓ 完成时间 标签（done_at 读链路没通？）')
  console.log('  OK：完成卡片显示 ✓ 完成时间')

  if (problems.length > 0) {
    throw new Error(`控制台有 ${problems.length} 条问题：\n  ${problems.slice(0, 5).join('\n  ')}`)
  }
  console.log('PASS：看板完成时间（done_at 读链路 + 卡片渲染，零控制台报错）')
} finally {
  await browser.close()
}
