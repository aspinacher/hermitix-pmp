/**
 * S-188 步骤 3：动作「被谁引用」可见（真浏览器验，不靠推断）。
 *
 * 用户痛点「动作找不到在哪里定义」的背面：内置动作是**数据行**、用户可改可删，
 * 但改之前看不到影响面。
 *
 * 覆盖：① 动作列表有「被引用」列 ② 未被引用时显示「未被引用」
 * ③ 被引用时显示「N 条编排」且点开抽屉列出编排名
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

// ── 造两个动作：一个被编排引用，一个不被引用 ──
const usedName = `S188-used-${STAMP}`
const freeName = `S188-free-${STAMP}`
const usedId = (await api('POST', '/api/v1/ops/actions', {
  name: usedName, kind: 'COMMAND', command: 'echo {msg}',
  params: JSON.stringify([{ name: 'msg', required: true }]),
})).json?.data?.id
const freeId = (await api('POST', '/api/v1/ops/actions', {
  name: freeName, kind: 'COMMAND', command: 'echo hi',
})).json?.data?.id
check(!!usedId && !!freeId, '两个动作已建', `used=${usedId} free=${freeId}`)

// 造一条编排，只引用 used
const planId = (await api('POST', '/api/v1/ops/pipelines', {
  name: `S188-ref-${STAMP}`,
  description: '',
  steps: JSON.stringify([{ seq: 1, actionId: usedId }]),
})).json?.data?.id
check(!!planId, '编排已建（引用 used）', `id=${planId}`)

await page.goto(`${SHELL}/ops/actions`, { waitUntil: 'networkidle' })
await page.waitForTimeout(3000)

// ── ① 卡片态：「被引用」状态标识存在（S-277 P2：表格改卡片，e2e 同步）──
check(await page.getByText('未被引用', { exact: false }).count() > 0, '动作卡片有「被引用」状态标识')

// ── ② 未被引用的显示「未被引用」 ──
const freeRow = page.locator('.ant-card.action-card', { hasText: freeName }).first()
const freeText = await freeRow.innerText().catch(() => '')
check(/未被引用/.test(freeText), '未被引用的动作显示「未被引用」')

// ── ③ 被引用的显示 N 条编排，点开抽屉列出来 ──
const usedRow = page.locator('.ant-card.action-card', { hasText: usedName }).first()
const usedText = await usedRow.innerText().catch(() => '')
check(/1 条编排/.test(usedText), '被引用的动作显示「1 条编排」', usedText.replace(/\s+/g, ' ').slice(0, 80))

await usedRow.locator('button:has-text("编排")').first().click()
await page.waitForTimeout(600)
const drawerText = await page.locator('.ant-drawer').first().innerText().catch(() => '')
check(await page.locator('.ant-drawer').count() > 0, '点开引用抽屉')
check(/(编排引用|这些编排引用)/.test(drawerText), '抽屉标题说明「被这些编排引用」')
check(drawerText.includes(`S188-ref-${STAMP}`), '抽屉里列出具体编排名')

await api('DELETE', `/api/v1/ops/pipelines/${planId}`, undefined)
await api('DELETE', `/api/v1/ops/actions/${usedId}`, undefined)
await api('DELETE', `/api/v1/ops/actions/${freeId}`, undefined)
check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 2).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-188 引用可见性 e2e 通过' : 'S-188 引用可见性 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
