/** 一次性诊断(T-18 P1 浏览器行为):/artifacts 的 chunk 请求与解析实况。 */
import { chromium } from 'playwright'
const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const browser = await chromium.launch({ channel: 'chromium' })
try {
  const page = await browser.newPage()
  const chunkReqs = []
  page.on('response', (r) => { if (/pages-|manifest\.json/.test(r.url())) chunkReqs.push(r.status() + ' ' + r.url()) })
  page.on('pageerror', (e) => chunkReqs.push('pageerror: ' + e.message))
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', 'admin')
  await page.fill('input[type="password"]', 'Admin@123456')
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })
  await page.goto(SHELL + '/artifacts', { waitUntil: 'domcontentloaded' })
  await page.waitForTimeout(4000)
  const body = (await page.textContent('body')).replace(/\s+/g, ' ')
  console.log('=== 页面文本(260字):', body.slice(0, 260))
  console.log('=== chunk/manifest 请求:', JSON.stringify(chunkReqs, null, 1))
} finally { await browser.close() }