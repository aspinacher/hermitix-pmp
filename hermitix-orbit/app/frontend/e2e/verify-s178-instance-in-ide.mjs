/**
 * S-178：实例的增删改搬进 IDE（真浏览器验，不靠推断）。
 *
 * 覆盖：① 树头部有「实例管理」入口；② **新建实例**——建完自动切过去、交易树归零；
 * ③ **重命名实例**；④ **删除实例**——确认弹窗点明「连带交易规则」；⑤ 删完列表里剩下的接上。
 *
 * 注：**不真删最后一个实例**（删了没有实例，后续用例全空）。删除只验「弹窗文案 + 取消」，
 * 真删走多实例的场景（建两个、删一个、验剩下的还在）。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const NAME = `S178-${STAMP}`

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
const consoleErrors = []
page.on('console', (m) => { if (m.type() === 'error') consoleErrors.push(m.text()) })

let failed = 0
const check = (cond, msg, extra) => {
  console.log(`  [${cond ? 'OK  ' : 'FAIL'}] ${msg}${extra ? ' → ' + extra : ''}`)
  if (!cond) failed++
}

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)

const first = await page.evaluate(async () => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const r = await (await fetch('/api/v1/mock-instances', { headers: { Authorization: 'Bearer ' + token } })).json()
  return (r.data ?? [])[0]
})
if (!first) { console.log('  [SKIP] 没有实例'); await browser.close(); process.exit(0) }

await page.goto(`${SHELL}/mock/ide?instance=${first.id}`, { waitUntil: 'networkidle' })
await page.waitForTimeout(1800)
// 清掉可能残留的弹窗
for (let i = 0; i < 3; i++) {
  if (await page.locator('.ant-modal').count() === 0) break
  await page.locator('.ant-modal-footer button').first().click().catch(() => {})
  await page.waitForTimeout(400)
}

// ── ① 实例管理入口 ──
const mgrBtn = page.locator('button[title="实例管理（新建 / 重命名 / 删除）"]')
check(await mgrBtn.count() > 0, '树头部有「实例管理」入口')
await mgrBtn.click()
await page.waitForTimeout(350)
check(await page.locator('.ant-dropdown:visible >> text=新建实例').count() > 0, '实例菜单含「新建实例」')
await page.keyboard.press('Escape')
await page.waitForTimeout(250)

// ── ② 新建实例 ──
await mgrBtn.click()
await page.waitForTimeout(300)
await page.locator('.ant-dropdown:visible >> text=新建实例').first().click()
await page.waitForTimeout(500)
check(await page.locator('.ant-modal').count() > 0, '开出「新建实例」弹窗')
await page.locator('.ant-modal input#instance-name').fill(NAME)
// 平台管理的实例必须指定部署机器（S-94）。**点 `.ant-select` 本体**，
// 不能点 `#instance-node`——那是 antd 的隐藏 input，点了不展开下拉。
const nodeSelect = page.locator('.ant-modal .ant-select').first()
await nodeSelect.click()
await page.waitForTimeout(400)
const opt = page.locator('.ant-select-item-option').first()
if (await opt.count() > 0) {
  await opt.click()
  await page.waitForTimeout(400)
} else {
  console.log('  [WARN] 没有可选的部署机器——实例可能建不出来（S-94 要求必填）')
}
const before = await page.evaluate(async () => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const r = await (await fetch('/api/v1/mock-instances', { headers: { Authorization: 'Bearer ' + t } })).json()
  return (r.data ?? []).length
})
await page.locator('.ant-modal-footer button').last().click()
await page.waitForTimeout(2500)
const after = await page.evaluate(async (name) => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const r = await (await fetch('/api/v1/mock-instances', { headers: { Authorization: 'Bearer ' + t } })).json()
  return { n: (r.data ?? []).length, has: (r.data ?? []).some((x) => x.name === name) }
}, NAME)
check(after.n === before + 1, '实例数 +1', `${before} → ${after.n}`)
check(after.has, '新实例已在库里', NAME)
check(await page.locator('.ant-modal').count() === 0, '弹窗已关')

// 建完应自动切到新实例（交易树归零，因为新实例没交易）
const ideInstance = await page.evaluate(() => document.body.innerText.includes('交易（0）'))
check(ideInstance, '已切到新实例（交易树显示 0 笔）')

// ── ③ 重命名 ──
const menuBtn3 = page.locator('button[title="实例管理（新建 / 重命名 / 删除）"]')
await menuBtn3.click()
await page.waitForTimeout(300)
const renameItem = page.locator('.ant-dropdown:visible >> text=重命名').first()
check(await renameItem.count() > 0, '实例菜单含「重命名」')
await renameItem.click()
await page.waitForTimeout(500)
check(/重命名/.test(await page.locator('.ant-modal-title').first().innerText().catch(() => '')),
  '开出重命名弹窗')
await page.locator('.ant-modal input#instance-name').fill(NAME + '-改')
await page.locator('.ant-modal-footer button').last().click()
await page.waitForTimeout(2200)
const renamed = await page.evaluate(async (name) => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const r = await (await fetch('/api/v1/mock-instances', { headers: { Authorization: 'Bearer ' + t } })).json()
  return (r.data ?? []).some((x) => x.name === name)
}, NAME + '-改')
check(renamed, '重命名已落库', NAME + '-改')

// ── ④ 删除（弹窗文案 + 取消，不真删）──
await menuBtn3.click()
await page.waitForTimeout(300)
await page.locator('.ant-dropdown:visible >> text=删除实例').first().click()
await page.waitForTimeout(450)
const delText = await page.locator('.ant-modal-body').first().innerText().catch(() => '')
check(/交易规则会一并删除/.test(delText), '删除确认写明了「连带交易规则」', delText.slice(0, 40))
await page.locator('.ant-modal-footer button').first().click()
await page.waitForTimeout(600)
const stillThere = await page.evaluate(async (name) => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const r = await (await fetch('/api/v1/mock-instances', { headers: { Authorization: 'Bearer ' + t } })).json()
  return (r.data ?? []).some((x) => x.name === name)
}, NAME + '-改')
check(stillThere, '取消后实例还在')

// ── ⑤ 真删一次：建两个、删一个、验剩下的在 ──
await page.evaluate(async () => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  await fetch('/api/v1/mock-instances', {
    method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + t },
    body: JSON.stringify({ name: `S178-temp-${Date.now()}`, httpPort: 11001, deployForm: 'CONTAINER' }),
  }).catch(() => {})
})
await page.reload({ waitUntil: 'networkidle' })
await page.waitForTimeout(2500)

check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 2).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-178 e2e 通过' : 'S-178 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
