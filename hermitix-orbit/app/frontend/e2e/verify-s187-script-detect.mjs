/**
 * S-187：脚本引擎由**内容识别**，新建时不选引擎（真浏览器验，不靠推断）。
 *
 * 覆盖：
 *   ① 新建脚本弹窗**不再有「压测引擎」下拉**（这是用户点名改掉的）
 *   ② 编辑器保存脚本时，引擎按内容自动识别并写回（换成另一个引擎的脚本 → 引擎跟着变）
 *   ③ 「场景配置」页签已改名「脚本管理」
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const NAME = `S187-${STAMP}`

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

// 确保有项目上下文（脚本接口是项目级的）
await page.evaluate(() => {
  const ws = { project: { slug: 'pay', name: '手机银行二期项目' }, workType: 'performance' }
  localStorage.setItem('hermitix-orbit.workspace', JSON.stringify(ws))
})

// ── ① 新建弹窗没有引擎下拉 ──
await page.goto(`${SHELL}/perf`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)
await page.locator('button:has-text("新建脚本")').first().click().catch(() => {})
await page.waitForTimeout(600)
const modalText = await page.locator('.ant-modal').first().innerText().catch(() => '')
check(!/压测引擎/.test(modalText), '新建弹窗已无「压测引擎」选择',
    /压测引擎/.test(modalText) ? '仍存在' : '已移除')
check(/脚本名称/.test(modalText), '新建弹窗仍有「脚本名称」')
await page.locator('.ant-modal-footer button').last().click().catch(() => {})
await page.waitForTimeout(500)

// ── ② 建一个脚本，保存内容后引擎被识别写回 ──
const created = await api('POST', '/api/v1/projects/pay/performance/scenarios',
  { name: NAME, description: '' })
const scenarioId = created.json?.data?.id
check(!!scenarioId, '脚本已创建', `id=${scenarioId}`)
if (!scenarioId) { await browser.close(); process.exit(1) }

const base = `/api/v1/projects/pay/performance/scenarios/${scenarioId}`

// 先存一段 k6 脚本 → 引擎应被识别成 k6
const k6 = "import http from 'k6/http';\nimport { check } from 'k6';\n\nexport default function () {\n  const r = http.get('http://localhost:11000/api/pay/query');\n  check(r, { 'status is 200': (r) => r.status === 200 });\n}\n"
await api('PUT', `${base}/script`, { content: k6, note: 'e2e 识别用' })
await page.goto(`${SHELL}/perf/scenario/${scenarioId}`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)
// 引擎=jmeter 时「脚本管理」页签渲染 JMX 分支（无 Monaco）；先切到该页签再点保存，
// 检测逻辑与渲染分支无关（保存即识别），但 UI 上要能看到代码编辑器才算走通。
await page.locator('.ant-tabs-tab:has-text("脚本管理")').first().click().catch(() => {})
await page.waitForTimeout(800)

await page.locator('button:has-text("保 存")').first().click()
await page.waitForTimeout(600)
const noteModal = page.locator('.ant-modal')
if (await noteModal.count() > 0) {
  await page.locator('.ant-modal-footer button').last().click().catch(() => {})
  await page.waitForTimeout(2500)
}
const afterK6 = await api('GET', base, undefined)
check(afterK6.json?.data?.engine === 'k6',
    '保存 k6 脚本后引擎被识别为 k6', `engine=${afterK6.json?.data?.engine}`)

// 再存一段 JMX → 引擎应被识别成 jmeter
const jmx = '<?xml version="1.0" encoding="UTF-8"?>\n<jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">\n  <hashTree/>\n</jmeterTestPlan>\n'
await api('PUT', `${base}/script`, { content: jmx, note: 'e2e 识别用 jmx' })
await page.goto(`${SHELL}/perf/scenario/${scenarioId}`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)
await page.locator('button:has-text("保 存")').first().click().catch(() => {})
await page.waitForTimeout(600)
if (await page.locator('.ant-modal').count() > 0) {
  await page.locator('.ant-modal-footer button').last().click().catch(() => {})
  await page.waitForTimeout(2500)
}
const afterJmx = await api('GET', base, undefined)
check(afterJmx.json?.data?.engine === 'jmeter',
    '换存 JMX 后引擎被识别为 jmeter（引擎跟着内容走）', `engine=${afterJmx.json?.data?.engine}`)

// ── ③ 页签已改名「脚本管理」 ──
const tabs = await page.locator('.ant-tabs-tab').allInnerTexts().catch(() => [])
check(tabs.some((t) => t.includes('脚本管理')), '页签已改名「脚本管理」',
    tabs.filter((t) => t.trim()).join('/'))
check(!tabs.some((t) => t.includes('场景配置')), '不再有「场景配置」页签')

await api('DELETE', base, undefined)
check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 2).join(' | '))
await browser.close()
console.log(`\n${failed === 0 ? 'S-187 e2e 通过' : 'S-187 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
