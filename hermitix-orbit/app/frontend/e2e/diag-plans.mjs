/** 一次性诊断:/perf/plans 的按钮定位问题实况。 */
import { chromium } from 'playwright'
const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const browser = await chromium.launch({ channel: 'chromium' })
try {
  const page = await browser.newPage()
  const reqs = []
  page.on('response', (r) => { if (/pages-|manifest\.json|perf-plans/.test(r.url())) reqs.push(r.status() + ' ' + r.url().slice(-60)) })
  page.on('pageerror', (e) => reqs.push('pageerror: ' + e.message.slice(0, 120)))
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', 'admin')
  await page.fill('input[type="password"]', 'Admin@123456')
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })
  await page.goto(SHELL + '/perf/plans', { waitUntil: 'domcontentloaded' })
  await page.waitForTimeout(5000)
  const body = (await page.textContent('body')).replace(/\s+/g, ' ')
  console.log('=== 页面文本(320字):', body.slice(0, 320))
  console.log('=== 按钮计数:', await page.locator('button:has-text("新建场景编排")').count())
  console.log('=== chunk/接口请求:', JSON.stringify(reqs, null, 1))
} finally { await browser.close() }