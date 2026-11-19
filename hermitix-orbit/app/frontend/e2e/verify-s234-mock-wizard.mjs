/**
 * S-234 P7：**新建挡板向导三步连做**。
 *
 * 覆盖：
 *   ① 点「新建挡板」出的是**向导**（有 Steps 条），不是一张平铺表单
 *   ② 第 ① 步只有「基本信息」的字段（看不到「部署机器」）
 *   ③ 「下一步」会**校验当前步**（不填名字点下一步 ⇒ 停在第 ① 步并标红）
 *   ④ 填了名字能进第 ② 步
 *   ⑤ 勾上「外部已有挡板」⇒ **只走 ① 步**（平台不部署它，那两步没意义）
 *
 * ⚠️ **需要容器环境**。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
const consoleErrors = []
page.on('console', (m) => { if (m.type() === 'error') consoleErrors.push(m.text()) })
page.on('pageerror', (e) => consoleErrors.push('pageerror: ' + e.message))

let failed = 0
const check = (cond, msg, extra) => {
  console.log(`  [${cond ? 'OK  ' : 'FAIL'}] ${msg}${extra ? ' → ' + extra : ''}`)
  if (!cond) failed++
}

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2000)

// 备一个实例（IDE 要有实例才能进）
const instance = await page.evaluate(async () => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const raw = await (await fetch('/api/v1/mock-instances', {
    headers: { Authorization: 'Bearer ' + token },
  })).json()
  const data = raw.data
  const rows = Array.isArray(data) ? data : (Array.isArray(data?.list) ? data.list : [])
  if (rows.length) return rows[0]
  const created = await (await fetch('/api/v1/mock-instances', {
    method: 'POST',
    headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: JSON.stringify({
      name: 'S237-probe', systemCode: 'sys1', httpPort: 11000,
      workDir: '/tmp/mock', deployForm: 'CONTAINER', external: 1,
    }),
  })).json()
  return created.data
})
if (!instance) {
  console.log('  [FAIL] 备不出挡板实例（前置没备好，不算通过）')
  await browser.close()
  process.exit(1)
}

await page.goto(`${SHELL}/mock/ide/${instance.id}`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2000)

await page.locator('button:has-text("新建挡板")').first().click()
await page.waitForTimeout(900)

// ① 是向导（有 Steps 条）
const steps = page.locator('.ant-steps').first()
check(await steps.count() > 0, '**新建出的是向导**（有 Steps 条）')
if (await steps.count() > 0) {
  const titles = await steps.locator('.ant-steps-item-title').allInnerTexts()
  check(titles.join('|').includes('基本信息') && titles.join('|').includes('运行时')
    && titles.join('|').includes('部署目标'),
  '三步标题正确', titles.join(' | '))
}

// ② 第 ① 步看不到「部署机器」
check(await page.locator('#instance-node').count() === 0, '第 ① 步**看不到「部署机器」**')
check(await page.locator('#instance-name').count() > 0, '第 ① 步有「实例名」')

// ③ 不填名字点下一步 ⇒ 停在第 ① 步
const nextBtn = page.locator('button:has-text("下一步")').first()
check(await nextBtn.count() > 0, '有「下一步」按钮')
if (await nextBtn.count() > 0) {
  await nextBtn.click()
  await page.waitForTimeout(700)
  check(await page.locator('#instance-name').count() > 0,
    '**不填名字点下一步 ⇒ 停在第 ① 步**（当前步先校验）')
  const errorText = await page.locator('.ant-form-item-explain-error').first().innerText().catch(() => '')
  check(errorText.includes('实例名'), '并标出「实例名」必填', errorText)
}

// ④ 填了名字能进第 ② 步
await page.locator('#instance-name').fill('S237-wizard-' + Date.now())
await nextBtn.click()
await page.waitForTimeout(800)
check(await page.locator('#instance-runtime').count() > 0, '进到第 ② 步（看得到「运行时实现」）')
check(await page.locator('#instance-node').count() === 0, '第 ② 步还看不到「部署机器」')

// ⑤ 回到第 ① 步勾「外部已有挡板」⇒ 只走一步
await page.locator('button:has-text("上一步")').first().click()
await page.waitForTimeout(600)
await page.locator('#instance-external').click()
await page.waitForTimeout(700)
const titles2 = await page.locator('.ant-steps-item-title').allInnerTexts()
check(titles2.length === 1, '**勾上「外部已有挡板」⇒ 只走 ① 步**', titles2.join(' | '))
check(await page.locator('button:has-text("下一步")').count() === 0,
  '外部登记时没有「下一步」（直接保存）')

check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 3).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-234 P7 e2e 通过' : 'S-234 P7 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
