// S-88 batch-3 真机三断言:裸路径调用后(scope 补前缀)复验——同 JVM 浏览器会话
import { chromium } from 'playwright'
const BASE = process.env.SHELL_URL || 'http://localhost:8080'
const results = []
const ok = (name) => { results.push('  ' + name + ' OK') }
const fail = (name, detail) => { results.push('  ✗ ' + name + (detail ? ': ' + detail : '')); process.exitCode = 1 }

const browser = await chromium.launch()
try {
  const page = await browser.newPage()
  await page.goto(BASE + '/', { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(BASE + '/', { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', 'admin')
  await page.fill('input[type="password"]', 'Admin@123456')
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 20000 })
  ok('登录(欢迎语)')
  // 页面上下文走裸路径 + workspace 注入(模拟插件页面 scope() 行为)
  const out = await page.evaluate(async () => {
    const ws = localStorage.getItem('hermitix-orbit.workspace')
    let slug = '', wt = 'functional'
    if (ws) { try { const j = JSON.parse(ws); slug = typeof j.project === 'string' ? j.project : (j.project.slug || ''); wt = j.workType || 'functional' } catch {} }
    if (!slug) {
      const token = sessionStorage.getItem('hermitix-orbit.token') || sessionStorage.getItem('token') || ''
      const headers = token ? { Authorization: 'Bearer ' + String(token).replace(/"/g, '') } : {}
      const r = await fetch('/api/v1/projects', { headers })
      const j = await r.json()
      const list = (j.data && j.data.list) || j.data || []
      slug = list[0] ? (list[0].slug || '') : ''
    }
    const token = sessionStorage.getItem('hermitix-orbit.token') || sessionStorage.getItem('token') || ''
    const headers = token ? { Authorization: 'Bearer ' + String(token).replace(/"/g, ''), 'Content-Type': 'application/json' } : { 'Content-Type': 'application/json' }
    // scope() 形态:裸路径 → 补前缀
    const scoped = (u) => `/api/v1/projects/${slug}/${wt}${u.slice('/api/v1'.length)}`
    const base = scoped('/api/v1/msg/entries')
    const o = { slug, base }
    const l1 = await (await fetch(base, { headers })).json()
    o.list1 = l1.code
    const stamp = 'e2e-' + Date.now()
    const s = await (await fetch(base, { method: 'POST', headers, body: JSON.stringify({ body: 'S-88 bare-path 复验 ' + stamp }) })).json()
    o.send = s.code
    const l2 = await (await fetch(base, { headers })).json()
    o.found = (l2.data || []).some((e) => (e.body || '').includes(stamp))
    return o
  })
  console.log('slug=', out.slug, '| base=', out.base)
  if (out.list1 === 0) ok('GET /msg/entries(裸路径+scope 补前缀)'); else fail('GET entries', 'code=' + out.list1)
  if (out.send === 0) ok('POST /msg/entries(发)'); else fail('POST entries', 'code=' + out.send)
  if (out.found) ok('发消息→列表可见'); else fail('列表可见')
} catch (e) {
  fail('异常', String(e).slice(0, 160))
} finally {
  await browser.close()
}
console.log('=== S-88 batch-3 真机三断言(裸路径形态) ===')
console.log(results.join('\n'))
