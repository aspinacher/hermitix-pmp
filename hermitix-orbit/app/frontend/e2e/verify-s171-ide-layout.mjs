/**
 * S-171 回归（容器 e2e）：挡板脚本 IDE 的布局修复。
 *
 * 用户 2026-11-01 贴截图：「布局太丑了重新设计」。实测出的四条：
 *   ① **高度靠猜**：`height: calc(100vh - 170px)` 硬编码猜外壳高度，而内容区是
 *      `<Content margin:16>`——实测内容区 820px 而 IDE 只有 730px，**下方白留 90px**。
 *   ② **工具条无主次**：8 个元素一行平铺（实例 / 状态 / 新建 / 保存 / 部署 / 停止 / 下发 / 打包 / 返回）。
 *   ③ **深色壳与平台割裂**：一组硬编码深色常量，而**平台没有暗色主题**、其余编辑器都是浅色。
 *   ④ **编辑器不等高**：写死 `height={520}`，容器更高时下方留白。
 *
 * 钉住四条对应断言 + 零报错。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })

const errors = []
page.on('pageerror', (e) => errors.push((e.stack || e.message).split('\n')[0]))
page.on('console', (m) => { if (m.type() === 'error') errors.push('[console] ' + m.text().slice(0, 140)) })

let failed = false
const check = (label, ok, detail) => {
  console.log(`${ok ? '✓' : '✗'} ${label}${detail ? '：' + detail : ''}`)
  if (!ok) failed = true
}

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)

// 找一个挡板实例进 IDE；**并确保它至少有一个交易**（否则验不到「编辑器填满」那一条）
const STAMP = Date.now()
const inst = await page.evaluate(async (stamp) => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + t }
  const list = await (await fetch('/api/v1/mock-instances', { headers: h })).json()
  const first = (list.data?.list ?? list.data ?? [])[0]  // S-234 分页化：data 为 {list,total}
  if (!first) return null
  const rules = await (await fetch(`/api/v1/mock-instances/${first.id}/rules`, { headers: h })).json()
  if ((rules.data?.list ?? rules.data ?? []).length === 0) {
    await fetch(`/api/v1/mock-instances/${first.id}/rules`, {
      method: 'POST', headers: h,
      body: JSON.stringify({ name: `s171-${stamp}`, method: 'GET', path: '/api/s171',
        respStatus: 200, respBody: '{}', delayMs: 0, enabled: 1, orderIndex: 0 }),
    })
  }
  return first.id
}, STAMP)
await page.evaluate(() => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({
  project: { slug: 'pay', name: '支付' }, workType: 'performance' })))
if (!inst) { console.log('✗ 无挡板实例（先跑 api_smoke 建 fixtures）'); process.exit(1) }
await page.goto(`${SHELL}/mock/ide/${inst}`, { waitUntil: 'networkidle' })
await page.waitForTimeout(3500)

const m = await page.evaluate(() => {
  const content = document.querySelector('.ant-layout-content')
  const ide = content?.firstElementChild
  const ratio = content && ide
    ? ide.getBoundingClientRect().height / content.getBoundingClientRect().height : 0
  const darkBlocks = [...document.querySelectorAll('div')].filter((d) => {
    const bg = getComputedStyle(d).backgroundColor
    return bg === 'rgb(37, 37, 38)' || bg === 'rgb(30, 30, 30)' || bg === 'rgb(45, 45, 45)'
  }).length
  const dividers = document.querySelectorAll('.ant-divider-vertical').length
  const statusEl = [...document.querySelectorAll('div')].find(
    (d) => /^(实例 |未选实例)/.test(d.textContent ?? '') && d.children.length <= 4)
  return {
    ratio: Number(ratio.toFixed(3)),
    darkBlocks,
    dividers,
    statusBottom: statusEl ? Math.round(statusEl.getBoundingClientRect().bottom) : null,
    viewportH: window.innerHeight,
  }
})

check('① IDE 填满内容区（不再靠 calc 猜高度）', m.ratio >= 0.99, `fill=${m.ratio}`)
check('③ 无硬编码深色块（壳跟随平台主题）', m.darkBlocks === 0, `深色块 ${m.darkBlocks} 个`)
check('② 工具条有分组（竖向分隔符）', m.dividers >= 1, `${m.dividers} 个分隔符`)
check('① 状态栏在视口内（不被裁）',
  m.statusBottom !== null && m.statusBottom <= m.viewportH,
  `statusBottom=${m.statusBottom} / viewport=${m.viewportH}`)

// ④ 编辑器填满：开一个交易文件后，Monaco 容器应接近内容区高度
const file = page.locator('text=main.groovy').first()
if (await file.count() > 0) {
  await file.click()
  await page.waitForTimeout(2500)
  const ed = await page.evaluate(() => {
    const host = document.querySelector('.monaco-editor')
    const content = document.querySelector('.ant-layout-content')
    return host && content
      ? Number((host.getBoundingClientRect().height / content.getBoundingClientRect().height).toFixed(3))
      : null
  })
  check('④ 编辑器填满（不再写死 520px）', (ed ?? 0) > 0.5, `editor/content=${ed}`)
} else {
  console.log('· ④ 跳过（该实例没有交易文件可开）')
}

check('⑤ 零 console 报错', errors.length === 0, errors.slice(0, 2).join(' | ') || '无')

// 清理：只删本次造的那条交易（按名字精确匹配，不碰别人的）
if (inst) {
  await page.evaluate(async ({ id, stamp }) => {
    const t = sessionStorage.getItem('hermitix-orbit.token')
    const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + t }
    const rules = await (await fetch(`/api/v1/mock-instances/${id}/rules`, { headers: h })).json()
    for (const r of rules.data?.list ?? rules.data ?? []) {
      if (r.name === `s171-${stamp}`) {
        await fetch(`/api/v1/mock-instances/${id}/rules/${r.id}`, { method: 'DELETE', headers: h })
      }
    }
  }, { id: inst, stamp: STAMP })
}

await browser.close()
console.log(failed ? '\n[fail] S-171 IDE 布局回归未过' : '\n[ok] S-171 容器验收通过（填满 + 浅色 + 分组工具条 + 编辑器等高）')
process.exitCode = failed ? 1 : 0
