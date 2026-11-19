import { chromium } from 'playwright'
const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
await page.goto('http://localhost:8080/', { waitUntil: 'networkidle' })
await page.locator('input#username').fill('admin')
await page.locator('input#password').fill('Admin@123456')
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)
const st = await page.evaluate(() => ({
  ss: Object.keys(sessionStorage),
  ls: Object.keys(localStorage),
  ssSample: Object.fromEntries(Object.keys(sessionStorage).map((k) => [k, (sessionStorage.getItem(k) ?? '').slice(0, 60)])),
  lsSample: Object.fromEntries(Object.keys(localStorage).map((k) => [k, (localStorage.getItem(k) ?? '').slice(0, 60)])),
}))
console.log(JSON.stringify(st, null, 1))
await browser.close()