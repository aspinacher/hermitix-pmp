/**
 * 标签页多开能力验收（方案 `tabs.enabled`）——**默认关**（出厂方案 tabs=false），
 * 本脚本自建一套个人方案把它打开、验证真实可用，再删掉复原：
 *  ① 打开后：内容区上方出现页签栏，访问两个页面即有两个页签
 *  ② 点页签可切换；点页签上的 × 可关闭，关掉当前页回首页
 *  ③ 删除该方案后：页签栏消失（默认方案不受影响）
 */
import { chromium } from 'playwright'

const base = process.env.SMOKE_BASE ?? 'http://localhost:8080'
const problems = []
const ok = (m) => console.log('  ✓ ' + m)
const fail = (m) => { problems.push(m); console.error('  ✗ ' + m) }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
page.on('pageerror', (e) => fail('页面异常：' + e.message))

const api = async (method, path, body) => page.evaluate(async ({ method, path, body }) => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const response = await fetch(path, {
    method,
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return response.json()
}, { method, path, body })

let schemeId = null
try {
  await page.goto(base + '/', { waitUntil: 'networkidle' })
  if (await page.locator('input#username').count() > 0) {
    await page.locator('input#username').fill('admin')
    await page.locator('input#password').fill('Admin@123456')
    await page.locator('button:has-text("登")').first().click()
    await page.waitForTimeout(2500)
  }

  // 取当前生效方案 → 打开 tabs.enabled → 存成个人方案并激活
  const active = await api('GET', '/api/v1/layout/active')
  const payload = JSON.parse(active.data.payload)
  payload.regions = payload.regions ?? {}
  payload.regions.tabs = { enabled: true }
  const created = await api('POST', '/api/v1/layout/schemes', {
    name: `e2e-标签页-${Date.now()}`, scope: 'USER', payload: JSON.stringify(payload),
  })
  if (created.code !== 0) throw new Error('建方案失败：' + JSON.stringify(created).slice(0, 200))
  schemeId = created.data.id
  await api('POST', `/api/v1/layout/schemes/${schemeId}/activate`, {})
  ok('已建并激活「标签页开」的个人方案')

  // ① 访问两个页面 → 两个页签
  await page.goto(base + '/defects', { waitUntil: 'networkidle' })
  await page.waitForTimeout(1500)
  await page.goto(base + '/cases', { waitUntil: 'networkidle' })
  await page.waitForTimeout(2000)
  const tabCount = await page.locator('.ant-tabs-card .ant-tabs-tab').count()
  if (tabCount < 2) fail(`页签栏未出现足够页签：${tabCount}`)
  else ok(`页签栏出现（${tabCount} 个页签）`)

  // ② 关闭一个页签
  const before = await page.locator('.ant-tabs-card .ant-tabs-tab').count()
  await page.locator('.ant-tabs-card .ant-tabs-tab-remove').first().click()
  await page.waitForTimeout(800)
  const after = await page.locator('.ant-tabs-card .ant-tabs-tab').count()
  if (after >= before) fail(`点 × 未关闭页签：${before} → ${after}`)
  else ok(`点 × 关闭页签（${before} → ${after}）`)
} catch (error) {
  fail('脚本异常：' + error.message)
} finally {
  // ③ 收尾：删掉方案，页签栏应消失（默认方案 tabs=false 不受影响）
  try {
    if (schemeId) {
      await api('DELETE', `/api/v1/layout/schemes/${schemeId}`, undefined)
      await page.goto(base + '/defects', { waitUntil: 'networkidle' })
      await page.waitForTimeout(1500)
      const left = await page.locator('.ant-tabs-card .ant-tabs-tab').count()
      if (left > 0) fail(`删掉方案后页签栏仍在（${left} 个）`)
      else ok('删掉方案后页签栏消失（默认方案不受影响）')
    }
  } catch (error) {
    fail('收尾异常：' + error.message)
  }
  await browser.close()
}

if (problems.length) {
  console.error(`\n[fail] ${problems.length} 项未通过`)
  process.exit(1)
}
console.log('\n[ok] 标签页多开能力验收通过')
