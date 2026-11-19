/**
 * 端到端：**高级配置随压测引擎调整界面**（S-64c 细化）——真浏览器实测。
 *
 * <p>覆盖：登录 → 造项目 + 两个场景（`engine=k6` 与 `engine=jmeter`）→ 分别进
 * `/perf/scenario/:id` 的「高级配置」页签，验：
 * ① **k6 场景**：引擎说明出现、JMeter(JMX) 专属块（监听器白名单 / 结果输出）**不显示**；
 * ② **jmeter 场景**：引擎说明**不显示**、JMeter 专属块**显示**——证明是**按引擎分发**，
 * 而不是「一律隐藏」。零控制台报错。</p>
 *
 * <p>运行：先起服务（容器），再 `SHELL_URL=http://localhost:8080 node e2e/verify-s64-engine-ui.mjs`。</p>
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

function check(label, ok, detail = '') {
  console.log(`  [${ok ? 'OK  ' : 'FAIL'}] ${label}${detail ? ' :: ' + detail : ''}`)
  if (!ok) process.exitCode = 1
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

  const sc = `e2e-s64-${STAMP}`
  await api(page, 'POST', '/api/v1/systems', { name: `e2e-S64系统-${STAMP}`, code: sc })
  const project = await api(page, 'POST', '/api/v1/projects', { name: `e2e-S64项目-${STAMP}`, slug: sc, systemCode: sc, visibility: 'PUBLIC' })
  if (project.code !== 0) throw new Error(`造数据失败：${project.message}`)
  const ws = { id: project.data.id, slug: sc, name: `e2e-S64项目-${STAMP}`, visibility: 'PUBLIC', systemId: project.data.id }
  await page.evaluate(({ ws }) => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project: ws, workType: 'performance' })), { ws })

  const k6Scenario = await api(page, 'POST', `/api/v1/projects/${sc}/performance/scenarios`, { name: `e2e-S64-k6-${STAMP}`, engine: 'k6' })
  const jmScenario = await api(page, 'POST', `/api/v1/projects/${sc}/performance/scenarios`, { name: `e2e-S64-jmeter-${STAMP}`, engine: 'jmeter' })
  if (k6Scenario.code !== 0 || jmScenario.code !== 0) throw new Error(`建场景失败：${k6Scenario.message} / ${jmScenario.message}`)

  /** 进某场景编辑页的「高级配置」页签，返回页面可见文本 + JMeter 专属 Divider 个数 */
  async function advancedProbe(id) {
    await page.goto(`${SHELL}/perf/scenario/${id}`, { waitUntil: 'domcontentloaded' })
    const tab = page.locator('.ant-tabs-tab', { hasText: '高级配置' })
    await tab.waitFor({ timeout: 30000 })
    await tab.click()
    await page.waitForTimeout(1000)
    return {
      text: await page.locator('body').innerText(),
      // 用 Divider 标题计数（说明文字里也会提到这些名字，不能只按文本包含判断）
      listenerDivider: await page.locator('.ant-divider-inner-text', { hasText: '监听器白名单' }).count(),
      resultDivider: await page.locator('.ant-divider-inner-text', { hasText: '结果输出' }).count(),
      domainDivider: await page.locator('.ant-divider-inner-text', { hasText: '域名绑定' }).count(),
    }
  }

  const k6 = await advancedProbe(k6Scenario.data.id)
  check('k6 场景显示引擎说明', k6.text.includes('JMeter(JMX) 专属的'))
  check('k6 场景隐藏「监听器白名单」块', k6.listenerDivider === 0, `divider=${k6.listenerDivider}`)
  check('k6 场景隐藏「结果输出」块', k6.resultDivider === 0, `divider=${k6.resultDivider}`)
  check('k6 场景隐藏「域名绑定」块', k6.domainDivider === 0, `divider=${k6.domainDivider}`)

  const jm = await advancedProbe(jmScenario.data.id)
  check('jmeter 场景不显示引擎说明', !jm.text.includes('JMeter(JMX) 专属的'))
  check('jmeter 场景显示「监听器白名单」块', jm.listenerDivider >= 1, `divider=${jm.listenerDivider}`)
  check('jmeter 场景显示「结果输出」块', jm.resultDivider >= 1, `divider=${jm.resultDivider}`)
  check('jmeter 场景显示「域名绑定」块', jm.domainDivider >= 1, `divider=${jm.domainDivider}`)

  if (problems.length > 0) {
    throw new Error(`控制台有 ${problems.length} 条问题：\n  ${problems.slice(0, 5).join('\n  ')}`)
  }
  console.log('PASS：高级配置按压测引擎分发（k6 隐 JMX 块 / jmeter 显，零控制台报错）')
} finally {
  await browser.close()
}
