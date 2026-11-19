/**
 * S-168 回归（容器 e2e）：**首页白屏**——用户报「首页挂了」的根因。
 *
 * 根因：`GET /api/v1/projects/{slug}/overview` 回的是 **`{projectId, widgets[]}`**（对象），
 * `Dashboard.tsx` 却当裸数组用 → `DashboardReports` 里 `widgets.filter(...)` 在对象上不存在
 * → 渲染期抛 `TypeError: e.filter is not a function` → React 卸载整棵树 → `#root` 空 = 白屏。
 *
 * **为什么难复现**：只有「`localStorage` 里存过工作空间」的用户才会走到那次请求
 * （`current?.slug` 为空时 useEffect 直接返回）——**干净登录态永远测不出来**。
 * 本脚本按这条路径逐档验证，确保不再回归。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }

const browser = await chromium.launch({ channel: 'chromium' })
let failed = false
const check = (label, ok, detail) => {
  console.log(`${ok ? '✓' : '✗'} ${label}${detail ? '：' + detail : ''}`)
  if (!ok) failed = true
}

/** 按「存过的工作空间」形状逐档验：是否白屏 / 有无 pageerror。 */
async function attempt(label, stored) {
  const page = await browser.newPage()
  const errs = []
  page.on('pageerror', (e) => errs.push((e.stack || e.message).split('\n')[0]))
  await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
  await page.locator('input#username').fill(ADMIN.username)
  await page.locator('input#password').fill(ADMIN.password)
  await page.locator('button:has-text("登")').first().click()
  await page.waitForTimeout(2500)
  await page.evaluate((s) => {
    if (s === null) { localStorage.removeItem('hermitix-orbit.workspace') }
    else { localStorage.setItem('hermitix-orbit.workspace', JSON.stringify(s)) }
  }, stored)
  await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
  await page.waitForTimeout(2200)
  const rootLen = await page.evaluate(() => document.getElementById('root')?.innerHTML.length ?? -1)
  const filterErr = errs.filter((e) => /filter is not a function/.test(e))
  const ok = rootLen > 1000 && filterErr.length === 0
  check(`${label}（#root=${rootLen} 字符）`, ok, errs.slice(0, 1).join('') || '无异常')
  await page.close()
}

await attempt('无 localStorage（基线）', null)
await attempt('存 workType', { workType: 'performance' })
await attempt('存 project（无 id）', { project: { slug: 'pay', name: '支付' }, workType: 'performance' })
await attempt('存 project（含 id）', { project: { slug: 'pay', name: '支付', id: 1 }, workType: 'performance' })

await browser.close()
console.log(failed ? '\n[fail] S-168 首页白屏回归未过' : '\n[ok] S-168 容器验收通过（各档工作空间下首页均不白屏）')
process.exitCode = failed ? 1 : 0
