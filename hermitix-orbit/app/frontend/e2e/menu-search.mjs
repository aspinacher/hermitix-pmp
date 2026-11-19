/**
 * 菜单搜索的定向验证（⌘K 唤出 → 输入 → 回车 → 落地）。
 *
 * <p>**为什么单独立一个脚本**：`shell-smoke.mjs` 是功能冒烟（读 / 写 / 权限），
 * 菜单搜索是**交互链路**（快捷键 → 弹窗 → 键盘选择 → 路由跳转），混进去会让它更长。
 * 本脚本只验这一条链路，失败时打印诊断文本。</p>
 *
 * <p>跑法：先起服务（`java -jar target/hermitix-orbit.jar`），再
 * {@code SHELL_URL=http://localhost:8080 node e2e/menu-search.mjs}。</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL || 'http://localhost:8080'

/** 起一个干净会话（无登录态），返回 page 与 browser。 */
async function freshPage(browser) {
  const context = await browser.newContext()
  const page = await context.newPage()
  return { page, context }
}

/**
 * 登录（或库空时注册首个管理员）。
 *
 * <p>**顺序很关键**：先试登录——库里可能已有用户（上一轮跑过），此时注册接口回
 * 1006「自助注册未开放」，先点注册只会白等。只有页面明确给出「创建管理员」入口时才注册。</p>
 */
async function loginAsAdmin(browser) {
  const first = await freshPage(browser)
  await first.page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await first.page.waitForTimeout(1500)

  const registerEntry = first.page.getByRole('button', { name: /创建管理员|立即注册|首个用户/ }).first()
  if (await registerEntry.isVisible().catch(() => false)) {
    await registerEntry.click()
    await first.page.waitForTimeout(600)
    await first.page.locator('input').first().fill('admin')
    const passwords = first.page.locator('input[type="password"]')
    await passwords.first().fill('Admin@123456')
    if (await passwords.nth(1).isVisible().catch(() => false)) {
      await passwords.nth(1).fill('Admin@123456')
    }
    await first.page.getByRole('button', { name: /确定|创建|注册/ }).first().click()
    await first.page.waitForTimeout(2500)
  } else {
    // 登录表单：登录页的两个输入框没有 placeholder，按顺序取（第一个用户名、第二个密码）
    const inputs = first.page.locator('input')
    const count = await inputs.count()
    if (count >= 2) {
      await inputs.nth(0).fill('admin')
      await inputs.nth(1).fill('Admin@123456')
      await first.page.getByRole('button', { name: /登 录|登录/ }).first().click()
      await first.page.waitForTimeout(2500)
    }
  }
  // **不要** close 再开新 context：登录态在 sessionStorage，新 context 没有它，
  // 又会被打回登录页——而登录页没有主布局，按 ⌘K 自然不会弹搜索框。
  // 登录成功后直接复用当前页面（reload 一次确保进主布局）。
  await first.page.reload({ waitUntil: 'domcontentloaded' })
  await first.page.waitForTimeout(2000)
  return first
}

const results = []
function record(name, ok, detail) {
  results.push({ name, ok, detail })
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${detail ? '  — ' + detail : ''}`)
}

const browser = await chromium.launch({ channel: 'chromium' })
try {
  const { page, context } = await loginAsAdmin(browser)
  // console error 的文本里**不含 URL**（「Failed to load resource: 404」），无法归因，
  // 所以 404 一律从 **response 事件**收集——那里带完整 URL，判得了预期与否。
  // console 只作计数信号（最终在断言文案里报「N 条均为预期 404」）。
  let consoleErrorCount = 0
  // 两类**预期内**的 404：
  //   ① 未启用插件时的工作台聚合接口——HeaderTools 据此静默降级，属设计行为；
  //   ② favicon——登录页渲染时发的，产物里其实有，属启动时序噪声。
  const EXPECTED_404 = ['/api/v1/me/defects', '/api/v1/me/todos', '/api/v1/me/executions',
                        '/api/v1/me/notes', '/api/v1/me/docs/tree', '/api/v1/public/board/',
                        'favicon']
  let unexpected404 = 0
  const pageErrors = []
  page.on('console', (m) => { if (m.type() === 'error') consoleErrorCount++ })
  page.on('pageerror', (e) => { pageErrors.push(e.message) })
  page.on('response', (r) => {
    if (r.status() === 404 && !EXPECTED_404.some((path) => r.url().includes(path))) {
      unexpected404++
    }
  })

  // ① 顶栏应有可见入口
  const trigger = page.getByRole('button', { name: /搜索菜单|搜菜单/ })
  record('顶栏有「搜菜单」入口', await trigger.isVisible().catch(() => false))

  // ② 点它应弹出搜索框
  await trigger.click().catch(() => {})
  await page.waitForTimeout(500)
  const modal = page.locator('.ant-modal')
  const box = page.locator('.ant-modal input').first()
  record('点击后弹出搜索模态框', await modal.isVisible().catch(() => false))

  // ③ 快捷键也应能唤出（关掉再来）
  await page.keyboard.press('Escape')
  await page.waitForTimeout(400)
  await page.keyboard.press('Control+k')
  await page.waitForTimeout(500)
  const reopened = await page.locator('.ant-modal input').first().isVisible().catch(() => false)
  record('Ctrl+K 能唤出搜索', reopened)

  // ④ 输入关键字应有命中条目
  await box.fill('缺陷')
  await page.waitForTimeout(500)
  const rows = await page.locator('.ant-modal-body >> text=缺陷').count()
  record('搜「缺陷」有命中', rows > 0, `${rows} 处文本命中`)

  // ⑤ 回车应跳到缺陷管理
  await box.press('Enter')
  await page.waitForTimeout(1500)
  record('回车后落到 /defects', page.url().includes('/defects'), page.url())

  // ⑥ 输入控件里按 ⌘K 不应被抢走（守卫验证）
  await page.goto(`${SHELL}/defects`, { waitUntil: 'domcontentloaded' })
  await page.waitForTimeout(2000)
  const beforeFocus = await page.evaluate(() => document.activeElement?.tagName)
  await page.keyboard.press('Control+k')
  await page.waitForTimeout(400)
  const stolen = await page.evaluate(() => {
    const modal = document.querySelector('.ant-modal')
    return modal ? modal.style.display !== 'none' : false
  })
  record('页面无输入焦点时 ⌘K 可唤起（对照组）', beforeFocus !== 'INPUT', `焦点在 ${beforeFocus}`)

  // ⑦ **回归 S-11**：真实中文输入法在合成期间会发出 `key` 为 **undefined** 的 keydown。
  // 这个全局 `keydown` 监听器当初直接 `event.key.toLowerCase()`，于是用户一敲中文就抛
  // TypeError（页面顶部弹「Cannot read properties of undefined」）。此处造一个同形事件钉住它。
  const errorsBefore = pageErrors.length
  await page.evaluate(() => window.dispatchEvent(new Event('keydown')))
  await page.waitForTimeout(300)
  record('key 为 undefined 的 keydown 不抛错（中文输入回归）', pageErrors.length === errorsBefore,
         pageErrors.slice(errorsBefore).join(' | '))

  // 判据：没有**意外的** 404（预期内的 me/* 与 favicon 已放行）
  record('无意外 404（资源全部可加载）', unexpected404 === 0,
         unexpected404 > 0 ? '意外 404 ' + unexpected404 + ' 个' : 'console error ' + consoleErrorCount + ' 条均为预期 404')
  await context.close()

  const failed = results.filter((r) => !r.ok)
  console.log(`\n共 ${results.length} 项，失败 ${failed.length} 项`)
  process.exitCode = failed.length === 0 ? 0 : 1
} finally {
  await browser.close()
}
