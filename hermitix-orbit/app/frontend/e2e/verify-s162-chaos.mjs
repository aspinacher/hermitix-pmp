/**
 * S-162 混沌演练闭环（**容器 e2e，自造 fixture，可重复跑**）。
 *
 * 背景：2026-10-31 交付的混沌 P1 有三个缺陷——① SQL 目录被同名 SELECT 截断（模板建不出来）、
 * ② update/delete 占位符与实参不符（场景改不了、删不掉）、③ 前端编辑场景不回传 targets，
 * 于是「整体替换」语义把已配目标**静默清空**。
 *
 * 本脚本按**用户视角**跑完整闭环，逐条断言：
 *   ① 故障模板：建 → 列表可见 → 详情带 creator（建档人）
 *   ② 演练场景：建（带 2 个目标）→ 详情带回 2 个目标
 *   ③ **编辑后目标仍在**（③是前端修的重点：PUT 必须原样回传 targets）
 *   ④ 跨工作类型越权编辑被 1003 拒，且数据不变
 *   ⑤ 删除后未删过滤查不到；模板仍在（模板是全局库，不随场景删）
 * 跑完删场景与项目，不留垃圾。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const SLUG = `s162-${STAMP}`
const WT = 'chaos'
const FAULT = `s162-fault-${STAMP}`

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()

const consoleErrors = []
page.on('console', (msg) => {
  if (msg.type() === 'error') consoleErrors.push(msg.text())
})

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2000)

const setWs = (slug) => page.evaluate((s) => {
  localStorage.setItem('hermitix-orbit.workspace',
    JSON.stringify({ project: { slug: s, name: 'S162' }, workType: 'chaos' }))
}, slug)

const api = async (method, path, body) => {
  const res = await page.evaluate(async ({ method, path, body }) => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const response = await fetch(path, {
      method,
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    return { status: response.status, json: await response.json() }
  }, { method, path, body })
  return res
}

let failed = false
const check = (label, ok, detail) => {
  console.log(`${ok ? '✓' : '✗'} ${label}${detail ? '：' + detail : ''}`)
  if (!ok) failed = true
}

const base = `/api/v1/projects/${SLUG}/${WT}`
let scenarioId = null
let templateId = null

try {
  // ---- fixture：复用已有被测系统，一个都没有才建 ----
  const systems = await api('GET', '/api/v1/systems')
  const existing = systems.json.data?.list ?? systems.json.data ?? []
  let systemCode = existing[0]?.code
  if (!systemCode) {
    systemCode = `s162sys-${STAMP}`
    await api('POST', '/api/v1/systems', { name: `S162 系统 ${STAMP}`, code: systemCode })
  }
  await api('POST', '/api/v1/projects', {
    name: `S162 ${STAMP}`, slug: SLUG, visibility: 'PUBLIC', systemCode,
  })
  await setWs(SLUG)

  // ---- ① 故障模板：建 / 列 / 详情 ----
  const created = await api('POST', `${base}/chaos-fault-templates`, {
    faultType: FAULT,
    faultName: 'S162 CPU 占用',
    paramSchema: '{"duration":"number"}',
    defaultSteadyState: '{"http":{"url":"http://t/health","expectStatus":200}}',
    description: 'S162 验证模板',
    enabled: true,
  })
  templateId = created.json.data?.id
  check('① 故障模板可新建（曾因同名 SELECT 覆盖 INSERT 而必失败）', templateId > 0, `id=${templateId}`)

  const detail = await api('GET', `${base}/chaos-fault-templates/${templateId}`)
  check('① 模板详情带 creator（建档人）', detail.json.data?.creator === ADMIN.username,
    `creator=${detail.json.data?.creator}`)

  const listed = await api('GET', `${base}/chaos-fault-templates`)
  const rows = listed.json.data ?? []
  check('① 模板列表含新建项', rows.some((r) => r.id === templateId), `共 ${rows.length} 条`)

  // ---- ② 演练场景：建（带 2 个目标）→ 详情带回 ----
  const targets = [
    { targetType: 'HOST', targetId: 1, targetName: 'node-a' },
    { targetType: 'HOST', targetId: 2, targetName: 'node-b' },
  ]
  const scenarioBody = (name) => ({
    name,
    description: 'S162 验证场景',
    faultType: FAULT,
    targetType: 'HOST',
    targetIds: '1,2',
    injectParams: '{"duration":60}',
    steadyState: '{"http":{"url":"http://t/health","expectStatus":200}}',
    blastRadius: 2,
    enabled: true,
    targets,
  })

  const scene = await api('POST', `${base}/chaos-scenarios`, scenarioBody(`S162 场景 ${STAMP}`))
  scenarioId = scene.json.data?.id
  check('② 演练场景可新建（引用的故障类型须在模板库里）', scenarioId > 0, `id=${scenarioId}`)

  const sceneDetail = await api('GET', `${base}/chaos-scenarios/${scenarioId}`)
  check('② 场景详情带回 2 个目标',
    (sceneDetail.json.data?.targets ?? []).length === 2,
    `targets=${(sceneDetail.json.data?.targets ?? []).length}`)

  // ---- ③ 编辑后目标仍在（前端修的重点）----
  const updated = await api('PUT', `${base}/chaos-scenarios/${scenarioId}`,
    scenarioBody(`S162 场景 ${STAMP} 改名`))
  check('③ 场景编辑成功（曾因占位符与实参不符而必失败）', updated.json.code === 0,
    `code=${updated.json.code} ${updated.json.message}`)
  const afterEdit = await api('GET', `${base}/chaos-scenarios/${scenarioId}`)
  const kept = (afterEdit.json.data?.targets ?? []).length
  check('③ **编辑后目标未被清空**', kept === 2, `targets=${kept}（前端 PUT 须回传 targets）`)
  check('③ 名称已更新', afterEdit.json.data?.name?.includes('改名'), afterEdit.json.data?.name)

  // ---- ④ 跨工作类型越权：编辑应被拒且数据不变 ----
  const wrongType = await api('PUT', `/api/v1/projects/${SLUG}/functional/chaos-scenarios/${scenarioId}`,
    scenarioBody('越权改名'))
  check('④ 跨工作类型编辑被拒', wrongType.json.code === 1003, `code=${wrongType.json.code}`)
  const notRenamed = await api('GET', `${base}/chaos-scenarios/${scenarioId}`)
  check('④ 越权未生效（名称未变）', !notRenamed.json.data?.name?.includes('越权'),
    notRenamed.json.data?.name)

  // ---- ⑤ 删除场景（模板是全局库，仍在）----
  const deleted = await api('DELETE', `${base}/chaos-scenarios/${scenarioId}`)
  check('⑤ 场景删除成功', deleted.json.code === 0)
  const gone = await api('GET', `${base}/chaos-scenarios/${scenarioId}`)
  check('⑤ 删后详情查不到', gone.json.code === 1004, `code=${gone.json.code}`)
  const tplStill = await api('GET', `${base}/chaos-fault-templates/${templateId}`)
  check('⑤ 故障模板仍在（全局库，不随场景删）', tplStill.json.code === 0)

  // ---- 页面可达性：两页都应渲染而不白屏 ----
  for (const [path, keyword] of [['/chaos/scenarios', '演练场景'], ['/chaos/fault-templates', '故障模板']]) {
    await page.goto(`${SHELL}${path}`, { waitUntil: 'networkidle' })
    await page.waitForTimeout(1200)
    const text = await page.locator('body').innerText()
    check(`⑥ ${path} 页面渲染（含「${keyword}」）`, text.includes(keyword))
  }
} finally {
  if (scenarioId) await api('DELETE', `${base}/chaos-scenarios/${scenarioId}`, undefined).catch(() => {})
  if (templateId) await api('DELETE', `${base}/chaos-fault-templates/${templateId}`, undefined).catch(() => {})
  await api('DELETE', `/api/v1/projects/${SLUG}`, undefined).catch(() => {})
  await browser.close()
}

if (consoleErrors.length > 0) {
  console.error(`✗ 控制台报错 ${consoleErrors.length} 条：`, consoleErrors.slice(0, 3))
  failed = true
}

console.log(failed ? '\n[fail] S-162 混沌闭环未通过' : '\n[ok] S-162 容器验收通过（模板 / 场景 / 目标保全 / 越权 / 删除）')
process.exitCode = failed ? 1 : 0
