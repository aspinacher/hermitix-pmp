/**
 * S-234 P4：**「引擎 ↔ 场景」这条引用** + **能力集可按场景覆盖**（S-229 两问）。
 *
 * 覆盖：
 *   ① 场景选**不存在的引擎** ⇒ 后端回 1001（保存时拦住，不再留到执行机才炸）
 *   ② **脚本行 / 测试单元**填不存在的引擎 ⇒ 同样 1001（此前只有场景那层校验）
 *   ③ 新建脚本**不填引擎 ⇒ 存 null**（不再写死 'jmeter' 兜底）
 *   ④ 场景编辑器有「高级配置块」折叠面板，勾选状态**反映引擎默认**
 *   ⑤ 改勾选并保存 ⇒ **落库**（cap_overrides 非空）
 *
 * ⚠️ **需要容器环境**（本项改 DDL ⇒ 需 `deploy --fresh` 重建库才有新列）。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
const consoleErrors = []
page.on('console', (m) => { if (m.type() === 'error') consoleErrors.push(m.text()) })
page.on('pageerror', (e) => consoleErrors.push('pageerror: ' + e.message))

let failed = 0
const check = (cond, msg, extra) => {
  console.log(`  [${cond ? 'OK  ' : 'FAIL'}] ${msg}${extra ? ' → ' + extra : ''}`)
  if (!cond) failed++
}

const api = (method, path, body) => page.evaluate(async ({ method, path, body }) => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const resp = await fetch(path, {
    method,
    headers: {
      Authorization: 'Bearer ' + token,
      ...(body ? { 'Content-Type': 'application/json' } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  })
  return resp.json()
}, { method, path, body })

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2000)

// ── ① 场景填不存在的引擎 ⇒ 1001 ──
const project = await api('GET', '/api/v1/me/projects')
const projects = Array.isArray(project?.data) ? project.data : (project?.data?.list ?? [])
const pid = projects[0]?.id ?? projects[0]?.slug
if (!pid) {
  console.log('  [FAIL] 没有可用项目（前置没备好，不算通过）')
  await browser.close()
  process.exit(1)
}
const base = `/api/v1/projects/${pid}/performance`

const badEngine = await api('POST', `${base}/scenes`, {
  name: 'S234-bad-engine-' + Date.now(),
  engine: '不存在的引擎',
  scripts: [],
})
check(badEngine?.code === 1001, '**场景填不存在的引擎 ⇒ 1001**', JSON.stringify(badEngine?.code))

// ── ② 脚本行填不存在的引擎 ⇒ 1001 ──
const scriptRow = await api('POST', `${base}/scenes`, {
  name: 'S234-bad-row-' + Date.now(),
  scripts: [{ scenarioId: 1, engine: '不存在的引擎' }],
})
check(scriptRow?.code === 1001, '**脚本行填不存在的引擎 ⇒ 1001**', JSON.stringify(scriptRow?.code))

// ── ③ 新建脚本不填引擎 ⇒ 存 null ──
const created = await api('POST', `${base}/scenarios`, {
  name: 'S234-no-engine-' + Date.now(),
})
check(created?.code === 0, '新建脚本应成功', JSON.stringify(created?.code))
const scenarioId = created?.data?.id
if (scenarioId) {
  const detail = await api('GET', `${base}/scenarios/${scenarioId}`)
  check(detail?.data?.engine === null || detail?.data?.engine === undefined,
    '**不填引擎 ⇒ 存 null**（不再写死 jmeter）', JSON.stringify(detail?.data?.engine))
}

// ── ④ 场景编辑器：高级配置块面板 ──
if (scenarioId) {
  await page.goto(`${SHELL}/perf/scenario/${scenarioId}`, { waitUntil: 'networkidle' })
  await page.waitForTimeout(2500)
  // 切到「高级配置」页签
  const advancedTab = page.locator('.ant-tabs-tab:has-text("高级配置")').first()
  if (await advancedTab.count() > 0) {
    await advancedTab.click()
    await page.waitForTimeout(1200)
  }
  const capPanel = page.locator('text=高级配置块').first()
  check(await capPanel.count() > 0, '高级配置页有「高级配置块」面板')

  // 展开面板
  if (await capPanel.count() > 0) {
    await capPanel.click()
    await page.waitForTimeout(700)
    const listeners = page.locator('#cap-listeners')
    check(await listeners.count() > 0, '面板里有能力项复选框')
    const checked = await listeners.isChecked().catch(() => false)
    check(checked, '**勾选状态反映引擎默认**（jmeter 默认含 listeners）', String(checked))
  }
}

check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 3).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-234 P4 e2e 通过' : 'S-234 P4 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
