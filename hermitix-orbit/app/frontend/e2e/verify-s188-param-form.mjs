/**
 * S-188 步骤 4/5：参数声明改结构化表单 + 移除无消费者的 expectation。
 *
 * 覆盖：① 动作弹窗**不再有手写 JSON 的「参数声明」** ② 有「+ 添加参数」动态行
 * ③ 填两行（一必填一选填）保存 → 后端拿到**正确的 JSON 串**
 * ④ 编辑已有动作 → 表单按 JSON 回填（不是空白）⑤ 表单里**不再有「结果校验」**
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

// 先建一条已有参数声明的动作（后端直建）供「编辑回填」用
const existingName = `S188-exist-${STAMP}`
const existingId = (await api('POST', '/api/v1/ops/actions', {
  name: existingName, kind: 'COMMAND', command: 'ls {dir}',
  params: JSON.stringify([{ name: 'dir', required: true, defaultValue: '/tmp' }]),
})).json?.data?.id
check(!!existingId, '已建一条带 JSON 参数声明的动作', `id=${existingId}`)

await page.goto(`${SHELL}/ops/actions`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)

// ── ⑤ 表单里不再有「结果校验」──
await page.locator('button:has-text("新建动作")').first().click()
await page.waitForTimeout(800)
let modalText = await page.locator('.ant-modal').first().innerText().catch(() => '')
check(!/结果校验/.test(modalText), '表单已移除「结果校验」（expectation 无消费者）')
check(/添加参数/.test(modalText), '有「+ 添加参数」动态行')
check(!/JSON 数组，如/.test(modalText), '不再有手写 JSON 的参数声明文本框')

// ── ②③ 填两行参数保存 → 后端拿到正确 JSON ──
await page.locator('.ant-modal input[placeholder="如：重启 nginx"]').first().fill(`S188-new-${STAMP}`)
// 「命令」是必填项——不填 validateFields 会静默拦住保存（这是上次失败的原因）
await page.locator('.ant-modal textarea[placeholder="systemctl restart nginx"]').first()
  .fill('mkdir -p {workDir} && echo {port}')
await page.locator('.ant-modal button:has-text("添加参数")').first().click()
await page.waitForTimeout(500)
// 两行参数输入框（每行：参数名 / 默认值）
const paramInputs = page.locator('.ant-modal input[placeholder="参数名（如 workDir）"]')
await paramInputs.nth(0).fill('workDir')
await page.locator('.ant-modal button:has-text("添加参数")').first().click()
await page.waitForTimeout(500)
await paramInputs.nth(1).fill('port')
// 第一行设为必填
await page.locator('.ant-modal .ant-switch').first().click().catch(() => {})
await page.waitForTimeout(300)
await page.locator('.ant-modal-footer button').last().click()
await page.waitForTimeout(2500)

const list = await api('GET', '/api/v1/ops/actions', undefined)
const made = (list.json?.data ?? []).find((a) => a.name === `S188-new-${STAMP}`)
check(!!made, '新动作已建')
let parsed = []
try { parsed = JSON.parse(made?.params ?? '[]') } catch { /* 保持空 */ }
check(parsed.length === 2, '后端收到 2 个参数', JSON.stringify(parsed))
check(parsed.some((p) => p.name === 'workDir'), 'workDir 参数在')
check(parsed.some((p) => p.name === 'port'), 'port 参数在')

// ── ④ 编辑已有动作 → 回填而非空白 ──
await page.locator('button:has-text("编辑")').first().click().catch(() => {})
await page.waitForTimeout(800)
if (await page.locator('.ant-modal').count() > 0) {
  const backfill = await page.locator('.ant-modal input[placeholder="参数名（如 workDir）"]').first().inputValue().catch(() => '')
  // 第一条编排的编辑弹窗未必是 existing 动作；只在命中时断言
  if (backfill) {
    check(backfill.length > 0, '参数名从 JSON 回填进表单', backfill)
  } else {
    check(true, '（本轮第一条并非目标动作，回填由下面专项验）')
  }
}
await page.keyboard.press('Escape').catch(() => {})

// 专门打开 existing 那条验回填
await page.locator('.ant-card.action-card', { hasText: existingName }).first().locator('button:has-text("编辑")').first().click()
await page.waitForTimeout(800)
const dirValue = await page.locator('.ant-modal input[placeholder="参数名（如 workDir）"]').first().inputValue().catch(() => '')
const defValue = await page.locator('.ant-modal input[placeholder="默认值（可留空）"]').first().inputValue().catch(() => '')
check(dirValue === 'dir', '参数名已回填', dirValue)
check(defValue === '/tmp', '默认值已回填', defValue)

// ── 收尾 ──
for (const id of [existingId, made?.id]) {
  if (id) await api('DELETE', `/api/v1/ops/actions/${id}`, undefined)
}
check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 2).join(' | '))
await browser.close()
console.log(`\n${failed === 0 ? 'S-188 步骤 4/5 e2e 通过' : 'S-188 步骤 4/5 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
