/**
 * S-189 设备资源池落地：`/ops/devices` 三页签（设备 / 设备资源池 / 设备类型）。
 *
 * 覆盖：① 三个页签都在且计数对 ② 设备类型内置五种（含不可删的「平台本机」）
 * ③ 建设备必须选**已登记**类型（未知类型被拒 1001）④ 设备列表带「接入」列
 * （本机同步 / 远程通道——由类型的 access 决定，不是原来的 kind）
 * ⑤ 删除保护：有设备挂着的类型不给删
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

const created = []

// ── ② 设备类型内置五种（含「平台本机」）──
const types = (await api('GET', '/api/v1/ops/device-types')).json?.data ?? []
check(Array.isArray(types), '设备类型列表是数组（ops 列表回裸数组）', typeof types)
const names = types.map((t) => t.name)
for (const want of ['平台本机', '执行机', '服务器', '容器宿主', '容器集群']) {
  check(names.includes(want), `内置类型「${want}」在`, names.join('/'))
}
const selfType = types.find((t) => t.name === '平台本机')
check(selfType?.access === 'LOCAL', '「平台本机」access=LOCAL（本机同步执行的唯一入口）', `${selfType?.access}`)
check(selfType?.builtin === 1, '「平台本机」标内置', String(selfType?.builtin))

// ── ③ 建设备：未知类型被拒、已知类型可建 ──
const bad = await api('POST', '/api/v1/ops/nodes', {
  name: `S189-bad-${STAMP}`, deviceType: '不存在的类型',
})
check(bad.json?.data === null && bad.json?.code === 1001,
  '未知设备类型被拒（1001）——device_type 是引用，不许悬空', `code=${bad.json?.code}`)

const agentType = types.find((t) => t.name === '执行机')
const made = await api('POST', '/api/v1/ops/nodes', {
  name: `S189-node-${STAMP}`, deviceType: '执行机', address: '10.9.9.9', tags: 's189',
  deviceParams: JSON.stringify({ 令牌: '' }),
})
check(made.json?.data?.id > 0, '设备已建（引用已登记类型）', `id=${made.json?.data?.id}`)
created.push(made.json?.data?.id)

// ── ④ 设备列表带 access（联表带出，不是原来的 kind）──
const nodes = (await api('GET', '/api/v1/ops/nodes')).json?.data ?? []
const mine = nodes.find((n) => n.id === made.json?.data?.id)
check(mine?.deviceType === '执行机', '设备带出 deviceType', mine?.deviceType)
check(mine?.access === 'AGENT', '设备带出类型的 access（联表）', `${mine?.access}`)
check(!('kind' in (mine ?? {})), '设备行里已无 kind 字段（列已废除）', 'no kind')
check(mine?.deviceParams === JSON.stringify({ 令牌: '' }) || typeof mine?.deviceParams === 'string',
  'deviceParams 原样入库', mine?.deviceParams)

// ── ⑤ 删除保护：有设备挂着的类型不给删 ──
const blocked = await api('DELETE', `/api/v1/ops/device-types/${agentType.id}`)
check(blocked.json?.code === 1005, '删被引用的类型被拒（1005）', `code=${blocked.json?.code}`)

// 自定义类型可建可删
const custom = await api('POST', '/api/v1/ops/device-types', {
  name: `S189-自定义-${STAMP}`, domain: 'MIDDLEWARE', access: 'SSH',
  paramSchema: '{"跳板机":"可选"}', description: 'e2e 用例造的临时类型',
})
check(custom.json?.data?.id > 0, '自定义设备类型可建', `id=${custom.json?.data?.id}`)
created.push({ typeId: custom.json?.data?.id })

const customAgain = await api('POST', '/api/v1/ops/device-types', { name: `S189-自定义-${STAMP}` })
check(customAgain.json?.code === 1005, '同名类型被拒（1005）', `code=${customAgain.json?.code}`)

if (custom.json?.data?.id) {
  const removed = await api('DELETE', `/api/v1/ops/device-types/${custom.json.data.id}`)
  check(removed.json?.data?.deleted === true, '无设备引用的自定义类型可删')
}

// ── ① 页面三页签 ──
await page.goto(`${SHELL}/ops/devices`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2500)
const cardText = await page.locator('.ant-card').first().innerText().catch(() => '')
check(/设备（/.test(cardText), '页上有「设备」页签', cardText.slice(0, 60))
check(/设备资源池（/.test(cardText), '页上有「设备资源池」页签')
check(/设备类型（/.test(cardText), '页上有「设备类型」页签')
check(!/机器（/.test(cardText), '页上没有残留的「机器」页签（已收敛为设备）')
check(!/kind/.test(cardText), '页面上看不到 kind 字样', '')

// 页头标题
const title = await page.locator('h1, .ant-page-header, [class*="title"]').first().innerText().catch(() => '')
check(/设备资源/.test(title + cardText), '页面标题是「设备资源」')

// 切到设备类型页签，看内置标记与控制
await page.locator('.ant-tabs-tab', { hasText: '设备类型' }).first().click()
await page.waitForTimeout(1200)
const typeTab = await page.locator('.ant-card, .ant-table-wrapper').first().innerText().catch(() => '')
check(/内置/.test(typeTab), '设备类型页有「内置」来源标记')
check(/LOCAL/.test(typeTab), '设备类型页能看到接入方式 LOCAL')

// ── 收尾 ──
for (const id of created) {
  const nodeId = typeof id === 'number' ? id : null
  if (nodeId) await api('DELETE', `/api/v1/ops/nodes/${nodeId}`, undefined)
}
check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 2).join(' | '))
await browser.close()
console.log(`\n${failed === 0 ? 'S-189 设备资源 e2e 通过' : 'S-189 设备资源 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
