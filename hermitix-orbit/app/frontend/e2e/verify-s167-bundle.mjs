/**
 * S-167 回归（容器 e2e）：产物体积治理不能治坏功能。
 *
 * 背景：`@hermitix-orbit/plugin-ui` 的 barrel 曾**静态 re-export** Monaco（CodeEditor）与
 * Markdown（bytemd）编辑器 → 98 个 import 本包的文件（含登录页）都被迫背上它们，
 * 首屏未压缩 5.86MB。改 lazyBoundary 后首屏 1.45MB，且服务端开了 gzip。
 *
 * 钉住两条（**懒加载最怕的是「治好了体积、治坏了功能」**）：
 *   ① 首屏不拉 Monaco / Markdown 编辑器；
 *   ② 真要用编辑器时能**按需拉起并挂载**（不是「加载不出来」）。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()

const errors = []
let loaded = []
page.on('pageerror', (e) => errors.push((e.stack || e.message).split('\n')[0]))
page.on('console', (m) => { if (m.type() === 'error') errors.push('[console] ' + m.text().slice(0, 140)) })
page.on('response', (r) => { if (/\.js(\?|$)/.test(r.url())) loaded.push(r.url().split('/').pop()) })

let failed = false
const check = (label, ok, detail) => {
  console.log(`${ok ? '✓' : '✗'} ${label}${detail ? '：' + detail : ''}`)
  if (!ok) failed = true
}

const api = (method, path, body) => page.evaluate(async ({ method, path, body }) => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const r = await fetch(path, {
    method, headers: { 'Content-Type': 'application/json', ...(t ? { Authorization: 'Bearer ' + t } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: r.status, json: await r.json() }
}, { method, path, body })

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)

// ---- ① 首屏（登录后落到首页）不得含编辑器 chunk ----
await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.waitForTimeout(2000)
const firstPaint = [...new Set(loaded)]
const heavy = firstPaint.filter((f) => /CodeEditor|editor\.api|ts\.worker|Milkdown|Markdown-|bytemd/i.test(f))
check('① 首屏未加载 Monaco / Markdown 编辑器 chunk', heavy.length === 0,
  heavy.length ? heavy.join(', ') : `首屏 ${firstPaint.length} 个 JS`)

// 首页白屏（另一个缺陷）由 `verify-s168-home-whitescreen.mjs` 专管——此处不重复断言，避免两处定义漂移。
errors.length = 0

// ---- ② 非 JMX 脚本编辑器：应**按需**拉起 Monaco 并挂载 ----
const base = '/api/v1/projects/pay/performance'
const sc = await api('POST', `${base}/scenarios`, { name: `s167-k6-${STAMP}`, engine: 'k6' })
const sid = sc.json.data?.id
check('② 造 k6 脚本（验证用）', Boolean(sid), sc.json.message ?? `id=${sid}`)

if (sid) {
  // 插件页按「项目 × 类型」取数：要预置工作空间，否则页面拿不到脚本、编辑器不挂载
  await page.evaluate(() => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({
    project: { slug: 'pay', name: '支付' }, workType: 'performance' })))
  loaded = []
  errors.length = 0
  await page.goto(`${SHELL}/perf/scenario/${sid}`, { waitUntil: 'networkidle' })
  await page.waitForTimeout(5000)
  const mono = [...new Set(loaded)].filter((f) => /CodeEditor|editor\.api|worker/i.test(f))
  check('② 编辑器页按需拉起了 Monaco', mono.length > 0, mono.slice(0, 3).join(', ') || '未拉起')
  check('② Monaco 真的挂载了（.monaco-editor 容器）',
    (await page.locator('.monaco-editor').count()) > 0)
  check('② 编辑器页无异常', errors.length === 0, errors.slice(0, 2).join(' | ') || '无')
  await api('DELETE', `${base}/scenarios/${sid}`, undefined)
}

await browser.close()
console.log(failed
  ? '\n[fail] S-167 回归未过'
  : '\n[ok] S-167 容器验收通过（首屏轻载 + 编辑器按需挂载）')
process.exitCode = failed ? 1 : 0
