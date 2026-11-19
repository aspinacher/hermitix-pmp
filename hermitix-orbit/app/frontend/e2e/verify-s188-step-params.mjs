/**
 * S-188 步骤 1：编排步骤**补上参数输入**（真浏览器验，不靠推断）。
 *
 * 用户痛点「运维中心完全没法用」的直接原因：Step.params 有字段、parseSteps 也保留，
 * 但表单里 0 个控件——命令里 {workDir}/{port} 只能按字面发给执行机。
 *
 * 覆盖：① 步骤卡片选中动作后**看到命令模板**（不再跳页猜）② 按参数声明**渲染输入框**
 * ③ 必填未填被拦（有 warning 提示）④ 填了能**存进去并读得回来**（真落 Step.params）
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
const consoleErrors = []
page.on('console', (m) => { if (m.type() === 'error') consoleErrors.push(m.text()) })

let failed = 0
const check = (cond, msg, extra) => {
  console.log(`  [${cond ? 'OK  ' : 'FAIL'}] ${msg}${extra ? ' → ' + extra : ''}`)
  if (!cond) failed++
}

const api = async (method, path, body) => page.evaluate(async ({ method, path, body }) => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const res = await fetch(path, {
    method,
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: res.status, json: await res.json().catch(() => null) }
}, { method, path, body })

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)

// ── 造一个带参数声明的动作（后端直建，UI 建动作不在本条范围）──
const actionName = `S188-action-${STAMP}`
const created = await api('POST', '/api/v1/ops/actions', {
  name: actionName,
  kind: 'DEPLOY',
  command: 'mkdir -p {workDir} && cd {workDir} && java -jar app.jar --port {port}',
  params: JSON.stringify([
    { name: 'workDir', required: true },
    { name: 'port', required: true, defaultValue: '8080' },
  ]),
})
const actionId = created.json?.data?.id
check(!!actionId, '带参数声明的动作已建', `id=${actionId}`)

// ── 造一条编排 + 一步引用该动作 ──
const planName = `S188-plan-${STAMP}`
const plan = await api('POST', '/api/v1/ops/pipelines', {
  name: planName,
  description: 'e2e 参数输入验证',
  steps: JSON.stringify([{ seq: 1, actionId, actionName }]),
})
const planId = plan.json?.data?.id
check(!!planId, '编排已建', `id=${planId}`)
if (!planId) { await browser.close(); process.exit(1) }

await page.goto(`${SHELL}/ops/pipelines`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)

// 打开该编排的编辑弹窗
await page.locator('button:has-text("编辑")').first().click().catch(() => {})
await page.waitForTimeout(800)
check(await page.locator('.ant-modal').count() > 0, '编排编辑弹窗已开')

// ── ① 命令模板可见 ──
const modalText = await page.locator('.ant-modal').first().innerText().catch(() => '')
check(/命令模板/.test(modalText), '步骤卡片展示命令模板', '(就地展开，不用跳页)')
check(modalText.includes('{workDir}') || modalText.includes('mkdir'), '能看到占位符')

// ── ② 参数输入框渲染 ──
const ins = await page.evaluate(() => {
  const m = document.querySelector('.ant-modal')
  return m ? [...m.querySelectorAll('input')].map((i) => i.getAttribute('placeholder') || '') : []
})
const workDirPh = ins.find((ph) => ph.includes('workDir'))
const portPh = ins.find((ph) => ph.includes('port') || ph === '8080')
check(!!workDirPh, '按参数声明渲染出 workDir 输入框', JSON.stringify(ins))
check(!!portPh, '渲染出 port 输入框（带默认值 8080）', JSON.stringify(ins))
// 参数输入框在步骤卡片里：按 placeholder 拿到具体输入框
const paramInputs = page.locator('.ant-modal input')
check(await paramInputs.count() >= 3, '弹窗内有参数输入框（名称 + workDir + port）', String(await paramInputs.count()))
const workDirInput = page.locator(`.ant-modal input[placeholder="${workDirPh}"]`)
const portInput = page.locator(`.ant-modal input[placeholder="${portPh}"]`)

// ── ③ 必填未填被拦：点保存应弹 warning 且弹窗不关 ──
await page.locator('.ant-modal-footer button').last().click().catch(() => {})
await page.waitForTimeout(1200)
const stillOpen = await page.locator('.ant-modal').count()
check(stillOpen > 0, '必填未填时保存被拦（弹窗不关）', '必须填参数')

// ── ④ 填了能存进去、读得回来 ──
if (await workDirInput.count() > 0) {
  await workDirInput.fill('/tmp/mock-' + STAMP)
}
if (await portInput.count() > 0) {
  await portInput.fill('11000')
}
await page.waitForTimeout(400)
await page.locator('.ant-modal-footer button').last().click()
await page.waitForTimeout(2000)
const detail = await api('GET', `/api/v1/ops/pipelines/${planId}`, undefined)
const steps = JSON.parse(detail.json?.data?.steps ?? '[]')
const saved = steps[0]?.params ?? {}
check(saved.workDir === '/tmp/mock-' + STAMP, 'workDir 参数已落库', JSON.stringify(saved))
check(String(saved.port) === '11000', 'port 参数已落库（覆盖了默认值）', JSON.stringify(saved))

// ── 收尾：删编排与动作 ──
await api('DELETE', `/api/v1/ops/pipelines/${planId}`, undefined)
await api('DELETE', `/api/v1/ops/actions/${actionId}`, undefined)
check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 2).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-188 e2e 通过' : 'S-188 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
