import { chromium } from 'playwright'
const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
page.on('pageerror', (e) => console.log('[pageerror]', (e.stack || e.message).split('\n')[0]))
await page.goto('http://localhost:8080/', { waitUntil: 'networkidle' })
await page.locator('input#username').fill('admin')
await page.locator('input#password').fill('Admin@123456')
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)
await page.goto('http://localhost:8080/mock/ide?instance=40', { waitUntil: 'networkidle' })
await page.waitForTimeout(3000)
const info = await page.evaluate(() => {
  const content = document.querySelector('.ant-layout-content')
  const first = content?.firstElementChild
  return { url: location.pathname + location.search,
    firstHTML: first?.outerHTML?.slice(0, 400),
    dividers: document.querySelectorAll('.ant-divider-vertical').length,
    text: (content?.textContent ?? '').slice(0, 250) }
})
console.log(JSON.stringify(info, null, 1))
await browser.close()