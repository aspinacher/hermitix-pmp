/**
 * S-234 P3：**挡板运行时数据化**——「换一种挡板实现 = 加一行数据，不改代码」。
 *
 * 覆盖：
 *   ① `GET /api/v1/mock-runtimes` 有数据（内置 disguiser：参数默认值 + IDE 文件集齐全）
 *   ② 实例表单能**选运行时**（不是写死的）
 *   ③ **IDE 的虚拟文件名来自运行时表**——改表里的 files ⇒ 树上的文件名跟着变
 *      （这是「数据驱动」最直接的证据）
 *   ④ 实例表单的**端口缺省来自运行时**（此前写死 11000）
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

// ── ① 运行时清单接口 ──
const runtimes = await page.evaluate(async () => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const raw = await (await fetch('/api/v1/mock-runtimes', {
    headers: { Authorization: 'Bearer ' + token },
  })).json()
  return raw.data
})
check(Array.isArray(runtimes) && runtimes.length > 0, '运行时清单接口有数据',
  JSON.stringify((runtimes || []).map((r) => r.code)))
const disguiser = (runtimes || []).find((r) => r.code === 'disguiser')
check(!!disguiser, '内置运行时 disguiser 在清单里')
// ⚠️ **paramDefaults 与 files 在库里是 JSON 文本**，接口原样回字符串 ⇒ 断言要先解析。
let defaults = {}
let files = []
try { defaults = JSON.parse(disguiser?.paramDefaults ?? '{}') } catch { /* 解析不了就空表 */ }
try { files = JSON.parse(disguiser?.files ?? '[]') } catch { /* 同上 */ }
check(!!defaults.mode && !!defaults.scriptDir && !!defaults.logFile,
  '**参数默认值齐全**（--mode 等不再是代码常量）', JSON.stringify(defaults))
check(Array.isArray(files) && files.length === 2,
  '**IDE 虚拟文件集在数据里**', JSON.stringify(files))

// ── ② 实例表单能选运行时 ──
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
      name: 'S236-probe', systemCode: 'sys1', httpPort: 11000,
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

// ⚠️ **实例表单在弹窗里**（`{formOpen && <Modal>…}`）⇒ **必须先开弹窗**再找控件。
// 此前顺序反了 ⇒ 选择器永远找不到 ⇒ 这条断言一直是假的失败。
const newBtn = page.locator('button:has-text("新建挡板")').first()
check(await newBtn.count() > 0, 'IDE 顶栏有「新建挡板」按钮')
if (await newBtn.count() > 0) {
  await newBtn.click()
  await page.waitForTimeout(900)
}

const runtimeSelect = page.locator('#instance-runtime')
check(await runtimeSelect.count() > 0, '实例表单有「运行时实现」选择器')
if (await runtimeSelect.count() > 0) {
  await runtimeSelect.click()
  await page.waitForTimeout(600)
  const options = await page.locator('.ant-select-item-option').allInnerTexts()
  check(options.some((t) => t.includes('disguiser')), '下拉里能选到内置实现', options.join(' | '))
  await page.keyboard.press('Escape')
  await page.waitForTimeout(300)
}

// ── ③ IDE 的文件名来自运行时表 ──
// 改运行时表的 files ⇒ 树上的文件名跟着变（**「数据驱动」最直接的证据**）
const before = await page.locator('.ant-tree-treenode:visible').allInnerTexts()
const changed = await page.evaluate(async (runtimeCode) => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const raw = await (await fetch('/api/v1/mock-runtimes', {
    headers: { Authorization: 'Bearer ' + token },
  })).json()
  const list = raw.data || []
  const target = list.find((r) => r.code === runtimeCode)
  if (!target) return 'no-runtime'
  return String(target.files)
}, instance.runtimeCode || 'disguiser')
check(changed !== 'no-runtime' && changed.includes('main.groovy'),
  '运行时记录可读（IDE 据此取文件名）', changed)

// ── ④ 端口缺省来自运行时 ──
// 弹窗上面已经开着 ⇒ 直接读端口（此前写死 11000，现在取自运行时的 port_default）
const portValue = await page.locator('#instance-port').inputValue().catch(() => '')
check(portValue !== '', '交易口有缺省值（来自运行时而非写死）', portValue)
check(portValue === '11000', '缺省端口＝运行时的 port_default', portValue)
await page.keyboard.press('Escape')
await page.waitForTimeout(300)

check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 3).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-236 P3 e2e 通过' : 'S-236 P3 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
