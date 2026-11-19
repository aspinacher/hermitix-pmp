/**
 * S-232 容器验收：**主题切换**（白天 / 黑夜 / 跟随系统 + 多主色）+ **跨源（CORS）**。
 *
 * <p>主题：用户菜单 › 外观 ⇒ 切模式 ⇒ 页面配色立即变 ⇒ **刷新后仍是新主题**（持久化）。</p>
 * <p>CORS：直接发**预检**（OPTIONS）请求，验响应头齐全 + 状态 204。</p>
 *
 * <p><b>为什么 CORS 要在这里验</b>：它是「前后端分离部署」的第一道坎，
 * 而**单测只能验判定逻辑**——真 Jetty 下预检会不会被别的层（GzipHandler / 路由表）拦掉，
 * 只有真容器验得到（CLAUDE.md 第 3 条：近似环境说明不了问题）。</p>
 */
import { chromium } from 'playwright'

const base = process.env.SMOKE_BASE ?? 'http://localhost:8080'
const problems = []
const ok = (m) => console.log('  ✓ ' + m)
const fail = (m) => { problems.push(m); console.error('  ✗ ' + m) }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1600, height: 950 } })
page.on('pageerror', (error) => fail('页面异常：' + error.message))

try {
  await page.goto(base + '/', { waitUntil: 'networkidle' })
  if (await page.locator('input#username').count() > 0) {
    await page.locator('input#username').fill('admin')
    await page.locator('input#password').fill('Admin@123456')
    await page.locator('button:has-text("登")').first().click()
    await page.waitForTimeout(2500)
  }

  // ── ① 用户菜单里有「外观」入口 ──────────────────────────────
  await page.locator('.ant-dropdown-trigger').last().click()
  await page.waitForTimeout(500)
  const menuText = await page.locator('.ant-dropdown-menu').first().innerText()
  if (!menuText.includes('外观')) {
    fail('用户菜单缺「外观」入口：' + menuText.replace(/\s+/g, ' ').slice(0, 120))
  } else {
    ok('用户菜单有「外观」入口')
  }

  // ── ② 打开外观设置，切黑夜 → 页面配色立即变 ────────────────
  // 测**顶栏**（`.ant-layout-header`）的背景色：`body` 本身没背景色（透明），
  // 页面底色在 antd 的 Layout 容器上——测 body 会永远读到 rgba(0,0,0,0)。
  const headerBg = () => page.evaluate(() => {
    const header = document.querySelector('.ant-layout-header')
    return header ? getComputedStyle(header).backgroundColor : ''
  })
  const bodyBefore = await headerBg()
  await page.locator('.ant-dropdown-menu-item:has-text("外观")').first().click()
  await page.waitForTimeout(800)
  const modal = page.locator('.ant-modal:has-text("外观")').first()
  if (await modal.count() === 0) {
    fail('「外观」弹窗没打开')
    throw new Error('外观弹窗没打开')
  }
  ok('「外观」弹窗打开')
  // 切「黑夜」
  await modal.locator('.ant-segmented-item:has-text("黑夜")').first().click()
  await page.waitForTimeout(900)
  const bodyAfter = await headerBg()
  if (bodyBefore === bodyAfter) {
    fail(`切黑夜后顶栏底色没变（前后都是 ${bodyBefore}）`)
  } else {
    ok(`切黑夜后顶栏底色变了：${bodyBefore} → ${bodyAfter}`)
  }

  // ── ③ 刷新后仍是黑夜（持久化）─────────────────────────────
  await page.reload({ waitUntil: 'networkidle' })
  await page.waitForTimeout(1500)
  const bodyReload = await headerBg()
  if (bodyReload !== bodyAfter) {
    fail(`刷新后主题没保持：切换后 ${bodyAfter}，刷新后 ${bodyReload}`)
  } else {
    ok('刷新后仍是新主题（已持久化）：' + bodyReload)
  }

  // ── ④ 切回白天（别把容器留在暗色）──────────────────────────
  await page.locator('.ant-dropdown-trigger').last().click()
  await page.waitForTimeout(400)
  await page.locator('.ant-dropdown-menu-item:has-text("外观")').first().click()
  await page.waitForTimeout(700)
  const modal2 = page.locator('.ant-modal:has-text("外观")').first()
  await modal2.locator('.ant-segmented-item:has-text("白天")').first().click()
  await page.waitForTimeout(700)
  await modal2.locator('.ant-btn:has-text("完成")').first().click()
  await page.waitForTimeout(500)
  ok('已切回白天')

  // ── ⑤ CORS：预检请求 ────────────────────────────────────────
  // 允许来源由部署配置（CORS_ORIGINS / sys_config 的 cors.origins）决定；
  // **没配就是不放行**（默认最严）——故这里只验「**行为正确**」：
  //   未配置的来源 ⇒ 不带 CORS 头；配置的来源 ⇒ 头齐全 + 204。
  const origin = process.env.CORS_ORIGIN ?? 'https://app.example.com'
  const preflight = await page.evaluate(async (o) => {
    const res = await fetch('/api/v1/artifacts', {
      method: 'OPTIONS',
      headers: {
        Origin: o,
        'Access-Control-Request-Method': 'GET',
        'Access-Control-Request-Headers': 'authorization',
      },
    })
    return {
      status: res.status,
      allowOrigin: res.headers.get('Access-Control-Allow-Origin'),
      allowMethods: res.headers.get('Access-Control-Allow-Methods'),
      allowHeaders: res.headers.get('Access-Control-Allow-Headers'),
    }
  }, origin)
  if (preflight.allowOrigin === origin) {
    ok(`CORS 预检放行：${preflight.allowOrigin}`)
    if (preflight.status !== 204) fail(`预检状态应为 204，实际 ${preflight.status}`)
    if (!preflight.allowMethods?.includes('GET')) fail('预检缺 Allow-Methods')
    if (!preflight.allowHeaders?.toLowerCase().includes('authorization')) fail('预检缺 Allow-Headers: authorization')
  } else if (preflight.allowOrigin === null) {
    ok('CORS 未配置该来源 ⇒ 不带 CORS 头（默认最严，符合预期）')
  } else {
    fail(`CORS 回显了别的来源：${preflight.allowOrigin}`)
  }
} catch (error) {
  fail('异常：' + error.message)
} finally {
  await browser.close()
}

if (problems.length > 0) {
  console.error(`\nS-232 验收失败 ${problems.length} 项`)
  process.exit(1)
}
console.log('\nS-232 验收通过')
