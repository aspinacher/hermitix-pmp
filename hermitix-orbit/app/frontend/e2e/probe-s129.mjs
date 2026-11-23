import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const browser = await chromium.launch({ channel: 'chromium' })
try {
  const page = await browser.newPage()
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', 'admin')
  await page.fill('input[type="password"]', 'Admin@123456')
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })

  const projects = await page.evaluate(async () => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const res = await fetch('/api/v1/projects?pageSize=1', {
      headers: token ? { Authorization: 'Bearer ' + token } : {},
    })
    return res.json()
  })
  const first = (projects.data?.list ?? projects.data ?? [])[0]
  await page.evaluate((ws) => {
    localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({
      project: { slug: ws.slug, name: ws.slug, visibility: 'PUBLIC', systemId: ws.systemId },
      workType: 'functional',
    }))
  }, { slug: first.slug, systemId: first.id ?? first.slug })

  // 全页重载（工作空间在挂载时读入），再 pushState 切到 /cases
  await page.goto(SHELL + '/settings/text-overrides', { waitUntil: 'domcontentloaded' })
  await page.waitForSelector('text=提示文本', { timeout: 20000 })
  console.log('settings loaded ok')

  await page.evaluate((path) => {
    window.history.pushState({}, '', path)
    window.dispatchEvent(new PopStateEvent('popstate'))
  }, '/cases')
  await page.waitForTimeout(2500)
  const body = await page.evaluate(() => document.body.innerText.slice(0, 300).replace(/\n/g, ' | '))
  console.log('BODY: ' + body)
} finally {
  await browser.close()
}
