/**
 * 零插件冒烟：**一个插件都没有时，平台仍是一个完整可用的前端**。
 *
 * <p>后端以「禁用插件机制」启动（如 `PLUGIN_ENABLED=false`），验证：导航里有
 * 概览 / 项目设置 / 平台管理组（插件菜单不出现）、首页呈现「尚未启用任何功能模块」空态而不是报错、
 * 右上角用户区可打开个人资料弹窗、插件管理页仍可用、控制台零告警。</p>
 *
 * <p>运行：`SHELL_URL=http://localhost:8080 node e2e/shell-builtin-pages.mjs`</p>
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:5173'
const ADMIN = {
  username: process.env.ADMIN_USER ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'Admin@123456',
}

const browser = await chromium.launch({ channel: 'chromium' })
try {
  const page = await browser.newPage()
  const problems = []
  page.on('console', (message) => {
    if (message.type() !== 'error') {
      return
    }
    // 零插件模式下，外壳仍会拉各插件的「我的」接口（/api/v1/me/*）——端点不存在是**预期**的
    const url = message.location()?.url ?? ''
    if (url.includes('/api/v1/me/')) {
      return
    }
    problems.push(`console: ${message.text()}`)
  })
  page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`))

  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
  await page.fill('input[autocomplete="username"]', ADMIN.username)
  await page.fill('input[type="password"]', ADMIN.password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

  // 导航：项目设置与平台管理组在左侧栏；无首页。
  // S-232/S-244：项目级菜单已铺开为独立项且多由插件贡献——零插件时不渲染；「项目管理」入口已随
  // 布局改版移除（/pm 容器仅作旧路由直达，不占左栏），故不再断言它
  const topNav = await page.locator('.ant-menu-horizontal').innerText()
  if (topNav.includes('首页')) {
    throw new Error(`零插件时顶部导航不应有「首页」。实际：${topNav.replace(/\s+/g, ' ')}`)
  }
  const sideNav = await page.locator('.ant-layout-sider .ant-menu-root').innerText()
  for (const need of ['平台管理', '项目设置']) {
    if (!sideNav.includes(need)) {
      throw new Error(`左侧菜单缺少「${need}」。实际：${sideNav.replace(/\s+/g, ' ')}`)
    }
  }
  // 分组用**常展开的 item-group**渲染（非可折叠 submenu）；「平台管理」组成员直接可见
  const groups = await page.locator('.ant-layout-sider .ant-menu-item-group-title').allInnerTexts()
  for (const need of ['跨类型', '项目资产', '平台管理']) {
    if (!groups.includes(need)) {
      throw new Error(`左侧分组缺少「${need}」。实际：${groups.join(' ')}`)
    }
  }
  if (!sideNav.includes('基础配置') || !sideNav.includes('插件管理')) {
    throw new Error(`「平台管理」组应有「基础配置 / 插件管理」。实际：${sideNav.replace(/\s+/g, ' ')}`)
  }
  console.log(`  顶部（零插件）：${topNav.replace(/\s+/g, ' ').trim()}｜左侧：${sideNav.replace(/\s+/g, ' ').trim()}`)

  // 首页空态：是「正常状态」的措辞，不是错误
  await page.waitForSelector('text=尚未启用任何功能模块', { timeout: 20000 })
  if ((await page.locator('.ant-result-error').count()) > 0) {
    throw new Error('零插件首页不应出现错误态')
  }
  console.log('  首页空态 OK')

  // 个人中心已并入右上角：点用户区应能打开「个人资料」弹窗（不依赖插件）
  await page.locator('header .ant-space').last().click()
  await page.waitForSelector('text=个人资料', { timeout: 20000 })
  console.log('  右上角个人资料 OK')

  // 插件管理页仍可用（否则就自锁了：要靠插件才能装插件）
  await page.goto(`${SHELL}/settings/plugins`, { waitUntil: 'networkidle' })
  await page.waitForSelector('text=上传安装', { timeout: 20000 })
  console.log('  插件管理 OK')

  console.log(`=== 控制台问题：${problems.length} 条 ===`)
  problems.slice(0, 5).forEach((item) => console.log(`  ${item}`))
  if (problems.length > 0) {
    process.exitCode = 1
  } else {
    console.log('  无（无 console error / pageerror）')
  }
} finally {
  await browser.close()
}
