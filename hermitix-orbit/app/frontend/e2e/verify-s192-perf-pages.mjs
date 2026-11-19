/**
 * S-192 / S-194：性能域**今日新增入口**的容器验收——
 *
 * ① 测试记录页工具条有「报告模板 / 归入迭代 / 自动结论」，页内有「迭代」（S-194 补的列与筛选）；
 * ② 「报告模板」入口跳到 `/perf/report-templates`，能新建 → 列表出现 → 能删（S-192 补的「有接口无页面」）。
 *
 * 运行：`SHELL_URL=http://localhost:8080 node e2e/verify-s192-perf-pages.mjs`
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const TPL = `e2e模板${STAMP % 100000}`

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

// ① 测试记录页：工具条三项 + 迭代
await page.goto(`${SHELL}/perf/records`, { waitUntil: 'networkidle' })
await page.waitForSelector('text=测试记录', { timeout: 20000 })
check(await page.getByRole('button', { name: '报告模板' }).count() > 0, '工具条有「报告模板」')
check(await page.getByRole('button', { name: /归入迭代/ }).count() > 0, '工具条有「归入迭代」')
check(await page.getByRole('button', { name: /自动结论/ }).count() > 0, '工具条有「自动结论」')
check(/迭代/.test(await page.locator('body').innerText()), '页内有「迭代」（列 / 筛选）')

// ② 报告模板页：入口 → 新建 → 出现 → 删除
await page.getByRole('button', { name: '报告模板' }).click()
await page.waitForTimeout(1500)
check(page.url().includes('/perf/report-templates'), '「报告模板」跳到 /perf/report-templates', page.url())

await page.getByRole('button', { name: /新建模板/ }).click()
await page.waitForSelector('#tpl-name', { timeout: 10000 })
await page.locator('#tpl-name').fill(TPL)
await page.locator('.ant-modal-footer button:has-text("保存")').click()
await page.waitForTimeout(1500)
check(await page.locator(`text=${TPL}`).count() > 0, `新建的模板「${TPL}」出现在列表`)

// 清理即删：行内「删除」图标 → 确认
const row = page.locator('tbody tr').filter({ hasText: TPL }).first()
await row.getByRole('button').last().click()
await page.waitForTimeout(500)
await page.getByRole('button', { name: /确\s*定/ }).click()
await page.waitForTimeout(1200)
check(!(await page.locator('tbody').innerText()).includes(TPL), '删除后列表不再含该模板')

check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 2).join(' | '))
await browser.close()
console.log(`\n${failed === 0 ? 'S-192 性能域页面 e2e 通过' : 'S-192 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
