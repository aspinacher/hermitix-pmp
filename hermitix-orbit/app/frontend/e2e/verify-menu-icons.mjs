/**
 * S-89 图标验收：**左栏每一项都要有图标**（重点：项目资产那组只由 frontend.routes 声明，
 * 此前 catalog 不带 icon → 光头）。
 */
import { chromium } from 'playwright'

const base = process.env.SMOKE_BASE ?? 'http://localhost:8080'
const problems = []

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 950 } })
page.on('pageerror', (e) => problems.push('页面异常：' + e.message))
try {
  await page.goto(base + '/', { waitUntil: 'networkidle' })
  if (await page.locator('input#username').count() > 0) {
    await page.locator('input#username').fill('admin')
    await page.locator('input#password').fill('Admin@123456')
    await page.locator('button:has-text("登")').first().click()
    await page.waitForTimeout(2500)
  }
  await page.evaluate(() => {
    localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({
      project: { slug: 'pay', name: '支付服务', systemId: 1 }, workType: 'functional',
    }))
  })
  await page.goto(base + '/', { waitUntil: 'networkidle' })
  await page.waitForTimeout(2500)

  // 逐个菜单项检查是否有图标
  const rows = await page.locator('.ant-layout-sider .ant-menu-item').evaluateAll((nodes) => nodes.map((n) => ({
    label: (n.textContent ?? '').trim(),
    hasIcon: Boolean(n.querySelector('.anticon')),
  })))
  const missing = rows.filter((row) => !row.hasIcon && row.label)
  if (missing.length) {
    problems.push('无图标的左栏项：' + missing.map((row) => row.label).join(' / '))
  } else {
    console.log(`  ✓ 左栏 ${rows.length} 项全部有图标`)
  }
  // 重点抽查路由来源的六项
  for (const name of ['项目看板', '项目会议', '项目日程', '项目知识', '工作汇报', '问题分析']) {
    const hit = rows.find((row) => row.label === name)
    if (!hit) problems.push(`左栏缺「${name}」`)
    else if (!hit.hasIcon) problems.push(`「${name}」没有图标`)
    else console.log('  ✓ ' + name + ' 有图标')
  }
} catch (error) {
  problems.push('脚本异常：' + error.message)
} finally {
  await browser.close()
}
if (problems.length) {
  console.error('\n[fail]\n' + problems.join('\n'))
  process.exit(1)
}
console.log('\n[ok] 图标验收通过')
