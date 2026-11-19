/**
 * 端到端：**项目阶段的推进 / 回退**（T-8）——在真浏览器里点一次，验按钮真的接通了后端状态机。
 *
 * <p>覆盖：进 `/pm` › 「项目阶段」页签 → 对首个阶段点「推进」→ 该卡片状态变「已完成」
 * 且后继阶段变「进行中」→ 再点「回退」→ 状态回滚（实际完成时间被清）。全程控制台零报错。</p>
 *
 * <p>为什么要有它：`api_smoke` 只打到接口层，验不出「按钮有没有挂上、点下去有没有反应」。
 * 新按钮属于**用户可见**改动，故按协作规范用业务场景级 e2e 兜一层。</p>
 *
 * <p>运行：先起服务（容器），再 `SHELL_URL=http://localhost:8080 node e2e/phase-advance.mjs`。</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = {
  username: process.env.ADMIN_USER ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'Admin@123456',
}
const STAMP = Date.now()

/** 在页面上下文里以当前登录用户调后端（自动带上 sessionStorage 里的令牌） */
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
  page.on('console', (message) => {
    if (message.type() === 'error') {
      problems.push(`console: ${message.text()}`)
    }
  })
  page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`))

  // 登录（先清登录态，免得进到上一场景的页面）
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', ADMIN.username)
  await page.fill('input[type="password"]', ADMIN.password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

  // 造一个**专属项目**（唯一 slug），把工作空间切过去——阶段页才有独立数据、不污染别处
  const systemCode = `e2e-phase-sys-${STAMP}`
  await api(page, 'POST', '/api/v1/systems', { name: `e2e-阶段系统-${STAMP}`, code: systemCode })
  const slug = `e2e-phase-${STAMP}`
  const project = await api(page, 'POST', '/api/v1/projects', {
    name: `e2e-阶段项目-${STAMP}`, slug, systemCode, visibility: 'PUBLIC',
  })
  if (project.code !== 0) {
    throw new Error(`造数据失败（项目）：${project.message}`)
  }
  const workspace = {
    id: project.data.id, slug, name: `e2e-阶段项目-${STAMP}`, visibility: 'PUBLIC', systemId: project.data.id,
  }
  await page.evaluate(
    ({ workspace }) => localStorage.setItem(
      'hermitix-orbit.workspace', JSON.stringify({ project: workspace, workType: 'functional' })),
    { workspace },
  )

  // 进 /pm › 项目阶段（首次打开由后端幂等种入「启动 / 规划 / 执行 / 收尾」）
  await page.goto(`${SHELL}/pm`, { waitUntil: 'domcontentloaded' })
  await page.locator('.ant-tabs-tab', { hasText: '项目阶段' }).click()
  await page.waitForSelector('text=按 PMP 过程组划分的项目阶段', { timeout: 30000 })

  /** 取某个阶段名对应的卡片。
   *  先排掉外层容器卡（它是 `has` 的祖先，会连带匹配一切内部的阶段卡）——
   *  判据是它带「新建阶段」按钮，阶段卡不带。 */
  const cardOf = (name) => page.locator('.ant-card')
    .filter({ hasNot: page.locator('button', { hasText: '新建阶段' }) })
    .filter({ has: page.locator('.ant-card-head-title', { hasText: name }) })
    .first()
  const statusOf = (name) => cardOf(name).locator('.ant-tag').first().innerText()

  const start = cardOf('启动')
  if (await start.count() === 0) {
    throw new Error('未看到「启动」阶段卡片（默认模板未种入？）')
  }
  const before = await statusOf('启动')
  console.log(`  推进前：启动 = ${before}`)

  // 推进：启动 → 已完成，规划 → 进行中
  await start.locator('button', { hasText: '推进' }).click()
  await page.waitForFunction(
    (name) => {
      const title = [...document.querySelectorAll('.ant-card-head-title')]
        .find((node) => node.textContent?.includes(name))
      return title?.closest('.ant-card')?.querySelector('.ant-tag')?.textContent?.includes('已完成') ?? false
    }, '启动', { timeout: 20000 })
  const planAfter = await statusOf('规划')
  if (!planAfter.includes('进行中')) {
    throw new Error(`推进后「规划」应为进行中，实际：${planAfter}`)
  }
  console.log('  推进 OK：启动 → 已完成，规划 → 进行中')

  // 回退：启动 → 进行中
  await cardOf('启动').locator('button', { hasText: '回退' }).click()
  await page.waitForFunction(
    (name) => {
      const title = [...document.querySelectorAll('.ant-card-head-title')]
        .find((node) => node.textContent?.includes(name))
      return title?.closest('.ant-card')?.querySelector('.ant-tag')?.textContent?.includes('进行中') ?? false
    }, '启动', { timeout: 20000 })
  console.log('  回退 OK：启动 → 进行中')

  if (problems.length > 0) {
    throw new Error(`控制台有 ${problems.length} 条问题：\n  ${problems.slice(0, 5).join('\n  ')}`)
  }
  console.log('PASS：项目阶段推进 / 回退（零控制台报错）')
} finally {
  await browser.close()
}
