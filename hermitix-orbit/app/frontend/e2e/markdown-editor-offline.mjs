/**
 * 长文本框（Markdown 编辑器）的**离线自足性**：编辑一个长文本时不得访问任何第三方域名。
 *
 * <p><b>为什么值得一个 e2e</b>：平台是**内网交付**的，公网不可达。Vditor 默认
 * `cdn: 'https://unpkg.com/vditor@<version>'`，会去公网拉 i18n / 引擎等运行时资源。
 * 内网里这类请求通常**挂起等超时**而不是立刻失败——编辑器初始化于是迟迟不完成，
 * 把一个本来几十毫秒的生命周期竞态（初始化未完成时组件已卸载）放大成**常态报错**，
 * 用户在每一个长文本框上都会遇到。资源本就在 `node_modules/vditor/dist`，自托管即可。</p>
 *
 * <p>这个测试把「新的第三方请求」当成失败：谁再往编辑器里塞一个公网依赖，这里立刻红。
 * 顺带验编辑器**真的能用**（渲染出来且吃得进输入），避免「把 CDN 一关、编辑器成了空壳」。</p>
 *
 * <p>运行：`SHELL_URL=http://localhost:8080 node e2e/markdown-editor-offline.mjs`
 * （需后端 `editor.engine` 为 `vditor`——Vditor 是唯一会走 CDN 的引擎）。</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const USER = { username: process.env.E2E_USER ?? 'admin', password: process.env.E2E_PASSWORD ?? 'Admin@123456' }
/** 本站域名之外的请求：一律不该出现在「编辑一个长文本」这条路上 */
const OURS = new Set([new URL(SHELL).host])

const problems = []
const browser = await chromium.launch({ channel: 'chromium' })
try {
  const page = await browser.newPage({ viewport: { width: 1500, height: 950 } })
  page.setDefaultTimeout(20000)
  page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`))

  const external = []
  page.on('request', (request) => {
    const url = request.url()
    if (!url.startsWith('http')) {
      return
    }
    const host = new URL(url).host
    if (!OURS.has(host)) {
      external.push(`${request.method()} ${url}`)
    }
  })

  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', USER.username)
  await page.fill('input[type="password"]', USER.password)
  await page.click('button[type="submit"]')
  await page.waitForTimeout(4000)

  // 打开一个带长文本字段的弹窗（新建项目 › 描述），把编辑器完整跑起来
  await page.goto(`${SHELL}/projects`, { waitUntil: 'domcontentloaded' })
  await page.waitForTimeout(3000)
  await page.locator('button').filter({ hasText: '新建项目' }).first().click()

  // **等编辑器可见**，不要睡固定时长：Vditor 要懒加载自身（含从本站拉的 lute 引擎），
  // 慢机器上 6 秒都可能没就绪，固定 sleep 会假红。
  //
  // 先正经等 Vditor，等不到再退回「普通文本框」引擎的 textarea（`editor.engine=plain` 时）。
  // 注意别用逗号选择器：Vditor 内部带一个**隐藏的 textarea**，逗号选择器按 DOM 顺序取首个，
  // 会稳定选中那个永远不可见的。
  let visible = true
  try {
    await page.locator('.ant-modal .vditor-ir').first().waitFor({ state: 'visible', timeout: 25000 })
  } catch {
    try {
      await page.locator('.ant-modal textarea:visible').first().waitFor({ state: 'visible', timeout: 8000 })
    } catch {
      visible = false
    }
  }
  const editor = (await page.locator('.ant-modal .vditor-ir').count()) > 0
    ? page.locator('.ant-modal .vditor-ir').first()
    : page.locator('.ant-modal textarea:visible').first()
  console.log(`  ${visible ? 'OK  ' : 'FAIL'}  编辑器已渲染`)
  if (!visible) {
    problems.push('编辑器没渲染出来')
  }

  if (visible) {
    await editor.click()
    await page.keyboard.type('离线自检')
    await page.waitForTimeout(1500)
    const text = await editor.inputValue().catch(async () => await editor.innerText())
    const ok = (text ?? '').includes('离线自检')
    console.log(`  ${ok ? 'OK  ' : 'FAIL'}  编辑器可输入（${JSON.stringify((text ?? '').slice(0, 20))}）`)
    if (!ok) {
      problems.push('编辑器吃不到输入')
    }
  }

  // 再等一会，让编辑器的按需资源（i18n / 图标 / 引擎）都来得及请求
  await page.waitForTimeout(3000)

  const unique = [...new Set(external)]
  console.log(`  ${unique.length === 0 ? 'OK  ' : 'FAIL'}  未访问任何第三方域名（${unique.length} 条）`)
  unique.slice(0, 8).forEach((item) => console.log(`        - ${item}`))
  if (unique.length > 0) {
    problems.push(`编辑器访问了第三方域名：${unique.slice(0, 3).join(' , ')}`)
  }
} finally {
  await browser.close()
}

console.log(`=== 问题：${problems.length} 条 ===`)
problems.forEach((item) => console.log(`  ${item}`))
if (problems.length > 0) {
  process.exitCode = 1
}
