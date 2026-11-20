import { chromium } from 'playwright'

/**
 * S-98b W3 验收：压测脚本工作台（/perf/workbench/:id）——
 * 场景树渲染 / 编辑 scenario.jmx / 保存落工作副本 / 回读一致。
 */
const SHELL_URL = process.env.SHELL_URL ?? 'http://localhost:8080'
const STAMP = Date.now()
const NAME = `w3scen${STAMP % 1000000}`

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
const errors = []
page.on('pageerror', (err) => errors.push(String(err)))
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()) })

try {
  // 登录
  await page.goto(SHELL_URL + '/', { waitUntil: 'networkidle' })
  await page.locator('input#username').fill('admin')
  await page.locator('input#password').fill('Admin@123456')
  await page.locator('button:has-text("登")').first().click()
  await page.waitForTimeout(2000)

  // 选项目（perf API 是项目级：先拿第一个项目写入 workspace）
  const proj = await page.evaluate(async () => {
    const t = sessionStorage.getItem('hermitix-orbit.token')
    const res = await (await fetch('/api/v1/projects', { headers: { Authorization: 'Bearer ' + t } })).json()
    const list = res.data?.list ?? res.data ?? []
    return list[0] ?? null
  })
  if (!proj?.slug) throw new Error("无可用项目")
  await page.evaluate((p2) => {
    localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project: p2, workType: 'performance' }))
  }, proj)
  await page.reload({ waitUntil: 'networkidle' })
  await page.waitForTimeout(1500)
  console.log('✓ 项目上下文：' + proj.slug)

  // API 建场景（列表页同款端点）
  const ids = await page.evaluate(async (name) => {
    const t = sessionStorage.getItem('hermitix-orbit.token')
    const ws = JSON.parse(localStorage.getItem('hermitix-orbit.workspace') ?? '{}')
    const slug = ws.project?.slug
    const wt = ws.workType ?? 'performance'
    if (!slug) throw new Error('无项目上下文（先在工作区选项目）')
    const scope = (p) => '/api/v1/projects/' + slug + '/' + wt + p.slice('/api/v1'.length)
    const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + t }
    const created = await (await fetch(scope('/api/v1/scenarios'), { method: 'POST', headers: h, body: JSON.stringify({ name, description: 'S-98b W3 e2e' }) })).json()
    return { id: created.data?.id ?? created.id, raw: JSON.stringify(created).slice(0, 250) }
  }, NAME)
  if (!ids.id) throw new Error('场景创建失败')
  console.log('✓ 场景已创建 id=' + ids.id)

  // 进工作台（深链）
  await page.goto(`${SHELL_URL}/perf/workbench/${ids.id}`, { waitUntil: 'networkidle' })
  await page.waitForSelector('.monaco-editor .view-lines', { timeout: 20000 })
  console.log('✓ 工作台渲染（Monaco 就绪）')

  // 左栏场景名
  const sceneVisible = await page.locator(`text=${NAME}`).first().isVisible().catch(() => false)
  if (!sceneVisible) throw new Error('场景树未显示场景名')
  console.log('✓ 场景树渲染')

  // 编辑 JMX（Ctrl+A 删除 → insertText 合法最小 JMX 结构）
  await page.locator('.monaco-editor').first().click({ force: true })
  await page.evaluate(() => {
    const area = document.querySelector('.monaco-editor textarea.inputarea')
    if (area) area.focus()
    else console.warn("[FOCUS] no inputarea")
  })
  await page.waitForTimeout(300)
  await page.waitForTimeout(200)
  await page.keyboard.press('Control+A')
  await page.keyboard.press('Delete')
  const jmx = `<?xml version="1.0" encoding="UTF-8"?>\n<jmeterTestPlan version="1.2">\n  <hashTree>\n    <TestPlan>\n      <name>W3E2E</name>\n    </TestPlan>\n  </hashTree>\n</jmeterTestPlan>`
  await page.keyboard.insertText(jmx)
  await page.waitForTimeout(400)
  // Monaco autoClosing 可能补字符——统一退格一次（与 mock-ide 同法）
  await page.keyboard.press('Backspace')
  await page.waitForTimeout(300)
  const dirty = await page.locator('text=•').first().isVisible().catch(() => false)
  if (!dirty) throw new Error('脏标记未出现')
  console.log('✓ 编辑 + 脏标记')

  // W4：适配器动作组渲染（S-92b 形态一般化——动作由 adapter 声明、页面统一渲染）
  const dbgBtn = page.getByRole('button', { name: '调试脚本' })
  if (!(await dbgBtn.isVisible().catch(() => false))) throw new Error('适配器动作按钮（调试脚本）未渲染')
  console.log('✓ 适配器动作组渲染（调试脚本）')
  await dbgBtn.click()
  await page.waitForTimeout(1500)
  const msg = await page.locator('.ant-message').textContent().catch(() => '')
  if (!msg || !msg.includes('脚本校验')) throw new Error('调试动作未产生校验消息：' + msg)
  console.log('✓ 调试动作执行（' + msg.trim().slice(0, 60) + '）')

  // 保存
  await page.getByRole('button', { name: /保\s*存/ }).click()
  await page.waitForTimeout(2000)

  // 回读校验（API GET script 工作副本）
  const saved = await page.evaluate(async (sid) => {
    const t = sessionStorage.getItem('hermitix-orbit.token')
    const ws = JSON.parse(localStorage.getItem('hermitix-orbit.workspace') ?? '{}')
    const slug = ws.project?.slug
    const wt = ws.workType ?? 'performance'
    if (!slug) throw new Error('无项目上下文（先在工作区选项目）')
    const scope = (p) => '/api/v1/projects/' + slug + '/' + wt + p.slice('/api/v1'.length)
    const h = { Authorization: 'Bearer ' + t }
    const res = await (await fetch(scope(`/api/v1/scenarios/${sid}/script`), { headers: h })).json()
    return res.data?.content ?? res.content
  }, ids.id)
  if (!saved || !saved.includes('W3E2E')) {
    throw new Error('保存未落工作副本：' + String(saved).slice(0, 120))
  }
  console.log('✓ 保存落库（工作副本含编辑内容）')

  if (errors.length) console.log('控制台问题：', errors.slice(0, 2).join(' | ').slice(0, 200))
  if (errors.length) throw new Error('控制台有报错')
  console.log('  控制台无告警')
  console.log('[ok] 压测脚本工作台验收通过')
} catch (err) {
  console.error('[fail]', err.message || err)
  process.exitCode = 1
} finally {
  await browser.close()
}
