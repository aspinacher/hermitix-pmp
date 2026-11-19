/** 一次性诊断3:/perf/plans 页面标志(content 方式,零等待零 strict)。 */
import { chromium } from 'playwright'
const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const STAMP = Date.now()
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
  const api = (method, url, body) => page.evaluate(async ({ method, url, body }) => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const res = await fetch(url, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) }, body: body === undefined ? undefined : JSON.stringify(body) })
    return res.json()
  }, { method, url, body })
  const systemCode = 'dp3-sys-' + STAMP
  await api('POST', '/api/v1/systems', { name: 'dp3-系统-' + STAMP, code: systemCode })
  const slug = 'dp3-board-' + STAMP
  const project = await api('POST', '/api/v1/projects', { name: 'dp3-项目-' + STAMP, slug, systemCode, visibility: 'PUBLIC' })
  const P = '/api/v1/projects/' + slug + '/performance'
  const script = await api('POST', P + '/scenarios', { name: 'dp3-脚本-' + STAMP })
  await page.evaluate((ws) => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project: ws, workType: 'performance' })), { project: { slug, name: slug, visibility: 'PUBLIC', systemId: project.data.id }, workType: 'performance' })
  await page.goto(SHELL + '/perf/plans', { waitUntil: 'domcontentloaded' })
  await page.waitForTimeout(6000)
  const html = await page.content()
  const flags = {
    占位: html.includes('页面未随本次构建打包'),
    新建按钮: html.includes('新建场景编排'),
    空态: html.includes('请先选择一个项目'),
    加载失败: html.includes('加载失败') || html.includes('加载出错'),
    notFound: html.includes('页面不存在'),
    buttonCount: (html.match(/<button/g) || []).length,
  }
  console.log('=== 页面标志:', JSON.stringify(flags))
  const iBtn = html.indexOf('新建场景编排')
  if (iBtn >= 0) console.log('按钮上下文:', html.slice(iBtn - 200, iBtn + 80).replace(/\s+/g, ' '))
  const iPh = html.indexOf('页面未随本次构建打包')
  if (iPh >= 0) console.log('占位上下文:', html.slice(iPh - 100, iPh + 200).replace(/\s+/g, ' '))
} finally { await browser.close() }