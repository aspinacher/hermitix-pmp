import { chromium } from 'playwright'
const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
await page.goto('http://localhost:8080/', { waitUntil: 'networkidle' })
await page.locator('input#username').fill('admin')
await page.locator('input#password').fill('Admin@123456')
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)
const r = await page.evaluate(async () => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const resp = await fetch('/api/v1/mock-instances', { headers: { Authorization: 'Bearer ' + t } })
  const body = await resp.json().catch(() => ({}))
  return { tokenLen: (t ?? '').length, status: resp.status, code: body.code, dataLen: (body.data ?? []).length, first: (body.data ?? [])[0]?.name }
})
console.log(JSON.stringify(r))
await browser.close()