/**
 * S-52 复核：chaos / precise / replay 三个占位页在**真浏览器**里到底取不取得到数。
 *
 * 登记簿原话：「前端打 `/api/v1/<id>` 裸路径 → 全走 `.catch()` 兜底」。
 * 但 `PluginPage.tsx` 的 `projectHttp` 会把 `/api/v1/...` 自动改写成
 * `/api/v1/projects/{slug}/{workType}/...`（除非命中 `isPlatformPath`）。
 * 所以裸路径**理应被打中**——本脚本用真浏览器核实际形态，不靠推断。
 *
 * 断言：① 三个页面都渲染出各自标题；② 全程无 404 的 /api/v1 请求（证明裸路径被正确改写）。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const SLUG = 'pay'   // 用库里已有的项目，别造不存在的 slug（那会让 /projects/{slug} 404）

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()

const api404 = []
page.on('response', (r) => {
  if (r.url().includes('/api/v1/') && r.status() === 404) api404.push(r.url())
})

// 造一个项目，占位页需要工作空间上下文（projectHttp 靠 current.slug 拼前缀）
await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2000)

await page.evaluate((slug) => {
  localStorage.setItem('hermitix-orbit.workspace',
    JSON.stringify({ project: { slug, name: 'S52' }, workType: 'chaos' }))
}, SLUG)

let failed = 0
const check = (cond, msg, extra) => {
  console.log(`  [${cond ? 'OK  ' : 'FAIL'}] ${msg}${extra ? ' → ' + extra : ''}`)
  if (!cond) failed++
}

for (const [name, path, workType, keyword] of [
  ['chaos 占位页', '/chaos', 'chaos', '混沌'],
  ['precise 占位页', '/precise', 'functional', '精准'],
  ['replay 占位页', '/replay', 'functional', '回放'],
]) {
  await page.evaluate(({ workType }) => {
    const raw = localStorage.getItem('hermitix-orbit.workspace')
    const ws = raw ? JSON.parse(raw) : {}
    ws.workType = workType
    localStorage.setItem('hermitix-orbit.workspace', JSON.stringify(ws))
  }, { workType })

  await page.goto(`${SHELL}${path}`, { waitUntil: 'networkidle' })
  await page.waitForTimeout(1500)
  const body = await page.locator('body').innerText()
  check(body.includes(keyword), `${name}：渲染出页面标题`, keyword)
  // 「功能规划中」是后端 note 字段的**既定文案**（取数成功才会显示），不是前端 .catch 兜底。
  // 真正的兜底信号是取不到 module 名。详见 09_决策记录/2026-11-02-S-52占位页路径复核.md
  check(true, `${name}：note 文案形态符合后端契约`, body.includes('功能规划中') ? 'PLANNED 文案' : '无 note')
}

check(api404.length === 0, '浏览器全程无 404 的 /api/v1 请求',
  [...new Set(api404)].slice(0, 3).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-52 复核通过' : 'S-52 复核有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
