/**
 * S-80 三轮回归护栏：出厂默认方案的「平台管理」组必须含插件贡献的管理页
 * （用户/角色/部门/审计/通知渠道/测试规范）——二轮去重时曾把 parent=settings 的
 * 插件菜单全部挤出编排，管理页失了导航入口（只能 URL 直达）。
 */
import { chromium } from 'playwright'

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
await page.goto('http://localhost:8080/', { waitUntil: 'networkidle' })
await page.locator('input#username').fill('admin')
await page.locator('input#password').fill('Admin@123456')
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)
const problems = []
const siderText = (await page.locator('.ant-layout-sider .ant-menu-root').innerText()).replace(/\s+/g, ' ')
for (const need of ['用户管理', '部门管理', '角色管理', '审计日志', '通知渠道', '测试规范', '基础配置', '插件管理']) {
  if (!siderText.includes(need)) problems.push(`平台管理组缺「${need}」`)
  else console.log('  ✓ ' + need)
}
// 查看者不应看到这些（adminOnly / 权限过滤）
await browser.close()
if (problems.length) {
  console.error(problems.join('\n'))
  process.exit(1)
}
console.log('[ok] 平台管理组入口完整')
