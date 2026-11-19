/**
 * 端到端：**性能「测试目的」项目字典**（S-100；S-138 移到「测试编排」）——在真浏览器里验入口接通了后端。
 *
 * <p>覆盖：登录 → 造一个**专属项目**并切到「性能」工作类型 → 进 `/perf` 的**「测试编排」**页签：
 * ① 列头是「测试目的」；
 * ② 点「管理测试目的」开抽屉；
 * ③ 新增一条策略 → 出现在抽屉列表里；
 * ④ 删除该条 → 消失。全程控制台零报错。</p>
 *
 * <p>为什么要有它：`api_smoke` / 容器 curl 只验到接口层，验不出「列头在不在、抽屉挂没挂上、
 * 点下去有没有反应」。入口属**用户可见**改动，按协作规范用业务场景级 e2e 兜一层。</p>
 *
 * <p>运行：先起服务（容器），再 `SHELL_URL=http://localhost:8080 node e2e/verify-s100-strategy.mjs`。</p>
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

  // 登录
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', ADMIN.username)
  await page.fill('input[type="password"]', ADMIN.password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

  // 专属系统 + 项目（唯一 slug），工作空间切到「性能」类型
  const systemCode = `e2e-s100-sys-${STAMP}`
  await api(page, 'POST', '/api/v1/systems', { name: `e2e-S100系统-${STAMP}`, code: systemCode })
  const slug = `e2e-s100-${STAMP}`
  const project = await api(page, 'POST', '/api/v1/projects', {
    name: `e2e-S100项目-${STAMP}`, slug, systemCode, visibility: 'PUBLIC',
  })
  if (project.code !== 0) throw new Error(`造数据失败（项目）：${project.message}`)
  const workspace = { id: project.data.id, slug, name: `e2e-S100项目-${STAMP}`, visibility: 'PUBLIC', systemId: project.data.id }
  await page.evaluate(
    ({ workspace }) => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project: workspace, workType: 'performance' })),
    { workspace },
  )

  // S-138：测试目的整块移到「测试编排」页——列头与「管理测试目的」都在那儿
  // S-141：测试编排已是**顶栏里的独立路由** /perf/plans
  await page.goto(`${SHELL}/perf/plans`, { waitUntil: 'domcontentloaded' })
  await page.waitForSelector('button:has-text("管理测试目的")', { timeout: 30000 })

  const header = page.locator('.ant-table-thead')
  if (await header.locator('text=测试目的').count() === 0) {
    throw new Error('「测试编排」列头未见「测试目的」（S-138）')
  }
  console.log('  OK：「测试编排」列头为「测试目的」')

  // 开抽屉 → 新增（填名后回车，走 onPressEnter）→ 出现 → 删除 → 消失
  await page.locator('button', { hasText: '管理测试目的' }).click()
  const drawer = page.locator('.ant-drawer')
  // S-228：抽屉标题改「测试目的」、加「本项目 / 平台库」两页签（旧标题「测试目的（本项目）」已不存在）
  await drawer.getByText('测试目的', { exact: true }).waitFor({ timeout: 15000 })
  await drawer.locator('.ant-tabs-tab', { hasText: '本项目' }).waitFor({ timeout: 15000 })

  const name = `e2e策略-${STAMP}`
  const desc = `e2e策略描述-${STAMP}`
  await drawer.getByPlaceholder('新增测试目的名称（如 稳定性测试）').fill(name)
  // S-115：新增表单也带「描述」项，填了应显示在列表
  await drawer.getByPlaceholder('描述（可选）').fill(desc)
  await drawer.getByPlaceholder('新增测试目的名称（如 稳定性测试）').press('Enter')
  const row = drawer.locator('.ant-list-item').filter({ hasText: name })
  await row.waitFor({ timeout: 15000 })
  if (!(await row.innerText()).includes(desc)) {
    throw new Error('新增的测试目的未显示其描述（S-115）')
  }
  console.log(`  OK：新增「${name}」（含描述）出现在列表`)

  // 删掉刚建的那条（行内「删除」→ Popconfirm 确认）——antd 会在两个汉字间插空格，故用正则
  await row.locator('button', { hasText: /删\s*除/ }).click()
  await page.locator('.ant-popconfirm button', { hasText: /确\s*定/ }).click()
  await page.waitForFunction(
    (n) => ![...document.querySelectorAll('.ant-drawer .ant-list-item')]
      .some((item) => item.textContent?.includes(n)),
    name, { timeout: 15000 })
  console.log('  OK：删除后从列表消失')

  if (problems.length > 0) {
    throw new Error(`控制台有 ${problems.length} 条问题：\n  ${problems.slice(0, 5).join('\n  ')}`)
  }
  console.log('PASS：性能「测试目的」改名 + 管理抽屉增删（零控制台报错）')
} finally {
  await browser.close()
}
