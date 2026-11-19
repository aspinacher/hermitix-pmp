/**
 * 「系统设置 › 编辑器」的 Markdown 引擎下拉框（`editor.engine`）实测。
 *
 * <p>验的是**枚举选择的完整闭环**：控件形态（Select 而非 input、候选四项、不可清空）、
 * 每个引擎都能写进 `sys_config`、刷新后下拉回显一致。改这一项（或改
 * `SystemConfig` 的 `renderField` select 分支）后跑它即可。</p>
 *
 * <p>运行：`SHELL_URL=http://localhost:5173 node e2e/engine-select.mjs`
 * （需一个已装着插件的后端 + 一个在跑的前端；admin / Admin@123456 可用
 * `ADMIN_USER` / `ADMIN_PASSWORD` 覆盖）。</p>
 */
import { chromium } from 'playwright'

const BASE = process.env.SHELL_URL ?? 'http://localhost:5173'
const ADMIN = {
  username: process.env.ADMIN_USER ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'Admin@123456',
}

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
const problems = []
page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`))
page.on('console', (m) => {
  if (m.type() === 'error') problems.push(`console: ${m.text()}`)
})

function check(label, ok, detail = '') {
  console.log(`  [${ok ? 'OK  ' : 'FAIL'}] ${label}${detail ? ' :: ' + detail : ''}`)
  if (!ok) process.exitCode = 1
}

await page.goto(`${BASE}/`, { waitUntil: 'domcontentloaded' })
await page.evaluate(() => sessionStorage.clear())
await page.goto(`${BASE}/`, { waitUntil: 'networkidle' })
await page.fill('input[autocomplete="username"]', ADMIN.username)
await page.fill('input[type="password"]', ADMIN.password)
await page.click('button[type="submit"]')
await page.waitForSelector('text=欢迎', { timeout: 30000 })
check('登录成功', true)

// 直接进路由（侧边栏交互在无头下不稳）；字段在「编辑器」页签里，先切页签
await page.goto(`${BASE}/settings/config`, { waitUntil: 'networkidle' })
await page.locator('.ant-tabs-tab', { hasText: '编辑器' }).click()
await page.waitForSelector('text=Markdown 引擎', { timeout: 15000 })
await page.waitForTimeout(500)

const combo = page.locator('#editor\\.engine')
check('下拉控件存在（不再是 input）', await combo.count() > 0,
  await combo.count() > 0 ? `role=${await combo.first().getAttribute('role')}` : '未找到 #editor.engine')

// 展开看候选项（引擎清单由 shared 的 MARKDOWN_ENGINES 派生，加引擎时这里要同步）
await combo.first().click()
const optionTexts = await page.locator('.ant-select-item').allInnerTexts()
check('四个候选项', optionTexts.length === 4, optionTexts.map((t) => t.replace(/\s+/g, '')).join(' | '))
check('含默认项「普通文本框」', optionTexts.some((t) => t.includes('普通文本框')),
  optionTexts.map((t) => t.replace(/\s+/g, '')).join(' | '))

// 没有清空按钮
const clearBtn = page.locator('.ant-select-clear')
check('无清空按钮（allowClear=false）', await clearBtn.count() === 0)

// 逐引擎：PUT 写入 → 读回确认 → 刷新看下拉回显（UI 点击在无头下被动画干扰，
// 但控件形态上面已验；这里验「存得进、读得出、回显对」这条数据闭环）
for (const [value, label] of [
  ['plain', '普通文本框'],
  ['milkdown', 'Milkdown'],
  ['bytemd', 'ByteMD'],
  ['vditor', 'Vditor'],
]) {
  const token = await page.evaluate(() =>
    sessionStorage.getItem('hermitix-orbit.token')
      ?? JSON.parse(sessionStorage.getItem('hermitix-orbit.auth') ?? '{}')?.token ?? '')
  const written = await page.evaluate(async ([v, tk]) => {
    const r = await fetch('/api/v1/system/config', {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${tk}` },
      body: JSON.stringify({ 'editor.engine': v }),
    })
    return { status: r.status, body: await r.json() }
  }, [value, token])
  check(`PUT editor.engine=${value} 成功`, written.status === 200 || written.status === 204,
    `HTTP ${written.status} ${JSON.stringify(written.body).slice(0, 80)}`)

  const readBack = await page.evaluate(async ([tk]) => {
    const r = await fetch('/api/v1/system/config', {
      headers: { Authorization: `Bearer ${tk}` },
    })
    return (await r.json())?.data ?? {}
  }, [token])
  check(`sys_config 读回 editor.engine === ${value}`, readBack['editor.engine'] === value,
    `实际 ${readBack['editor.engine']}`)

  // 刷新后下拉回显（证明 setFieldsValue 对 select 的取值/显示映射正确）
  await page.goto(`${BASE}/settings/config`, { waitUntil: 'networkidle' })
  await page.locator('.ant-tabs-tab', { hasText: '编辑器' }).click()
  await page.waitForSelector('.ant-select-content', { timeout: 15000 })
  // antd 6：选中值渲染在与 input 同级的 .ant-select-content（带 title 属性）
  const shown = await page.evaluate(() => {
    const input = document.querySelector('input[id="editor.engine"]')
    const content = input?.closest('.ant-select')?.querySelector('.ant-select-content')
    return (content?.getAttribute('title') || content?.textContent || '').trim()
  })
  check(`刷新后下拉回显 ${label}`, shown.includes(label), shown)
}

if (problems.length) {
  console.log(`\n控制台问题 ${problems.length} 条：`)
  problems.slice(0, 10).forEach((p) => console.log('   ' + p))
  process.exitCode = 1
} else {
  console.log('\n控制台无 error / pageerror')
}
await browser.close()
