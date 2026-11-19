import { chromium } from 'playwright'
const SHELL = 'http://localhost:8080'
const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
page.on('pageerror', (e) => console.log('[pageerror]', (e.stack || e.message).split('\n')[0]))
await page.goto(SHELL + '/', { waitUntil: 'networkidle' })
await page.locator('input#username').fill('admin')
await page.locator('input#password').fill('Admin@123456')
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)
const inst = await page.evaluate(async () => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const list = await (await fetch('/api/v1/mock-instances', { headers: { Authorization: 'Bearer ' + t } })).json()
  return (list.data ?? [])[0]?.id ?? null
})
console.log('inst=', inst)
await page.goto(SHELL + '/mock/ide' + (inst ? '?instance=' + inst : ''), { waitUntil: 'networkidle' })
await page.waitForTimeout(3000)
const info = await page.evaluate(() => {
  const content = document.querySelector('.ant-layout-content')
  const first = content?.firstElementChild
  return {
    firstTag: first?.tagName,
    firstClass: first?.className?.slice?.(0, 80),
    firstH: first?.getBoundingClientRect().height,
    contentH: content?.getBoundingClientRect().height,
    text: (content?.textContent ?? '').slice(0, 300),
    dividers: document.querySelectorAll('.ant-divider-vertical').length,
    hasStatusBar: [...document.querySelectorAll('div')].some((d) => /^(实例 |未选实例)/.test(d.textContent ?? '')),
    bodyText: document.body.innerText.slice(0, 200),
  }
})
console.log(JSON.stringify(info, null, 1))
await browser.close()