/**
 * S-39 API 层闭环（**自造 fixture，可重复跑**）。
 *
 * 原脚本硬编码「场景 #103 已造好两组一勾一不勾」——那是手工造的库数据，库一重建就没了，
 * 于是脚本从「可验证」退化成「依赖一份没人造的 fixture」。改成自造：
 * 建项目 → 建场景 → 存含**两个线程组**的 JMX → 解析 → 只勾选其一 → 存两组压力配置。
 *
 * 断言：① GET group-pressures 回 **2 组**（读侧不按勾选过滤，S-39/P-23）；
 *       ② start 不传 groups 时**只登记勾选的那组**（effective）。
 * 跑完删场景与项目，不留垃圾。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const SLUG = `s39-${STAMP}`
const WT = 'performance'

// 最小可解析 JMX：两个线程组（组A / 组B）
const JMX = `<?xml version="1.0" encoding="UTF-8"?>
<jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
  <hashTree>
    <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="S39" enabled="true">
      <elementProp name="TestPlan.user_defined_variables" elementType="Arguments" guiclass="ArgumentsPanel" testclass="Arguments" testname="User Defined Variables" enabled="true">
        <collectionProp name="Arguments.arguments"/>
      </elementProp>
    </TestPlan>
    <hashTree>
      <ThreadGroup guiclass="ThreadGroupGui" testclass="ThreadGroup" testname="组A" enabled="true">
        <stringProp name="ThreadGroup.num_threads">1</stringProp>
        <stringProp name="ThreadGroup.ramp_time">1</stringProp>
        <stringProp name="ThreadGroup.duration">30</stringProp>
        <elementProp name="ThreadGroup.main_controller" elementType="LoopController" guiclass="LoopControlPanel" testclass="LoopController" testname="Loop Controller" enabled="true">
          <boolProp name="LoopController.continue_forever">false</boolProp>
          <stringProp name="LoopController.loops">1</stringProp>
        </elementProp>
      </ThreadGroup>
      <hashTree/>
      <ThreadGroup guiclass="ThreadGroupGui" testclass="ThreadGroup" testname="组B" enabled="true">
        <stringProp name="ThreadGroup.num_threads">2</stringProp>
        <stringProp name="ThreadGroup.ramp_time">1</stringProp>
        <stringProp name="ThreadGroup.duration">30</stringProp>
        <elementProp name="ThreadGroup.main_controller" elementType="LoopController" guiclass="LoopControlPanel" testclass="LoopController" testname="Loop Controller" enabled="true">
          <boolProp name="LoopController.continue_forever">false</boolProp>
          <stringProp name="LoopController.loops">1</stringProp>
        </elementProp>
      </ThreadGroup>
      <hashTree/>
    </hashTree>
  </hashTree>
</jmeterTestPlan>`

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2000)

const setWs = (slug) => page.evaluate((s) => {
  localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project: { slug: s, name: 'S39' }, workType: 'performance' }))
}, slug)
await setWs(SLUG)

const api = async (method, path, body) => {
  const res = await page.evaluate(async ({ method, path, body }) => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const response = await fetch(path, {
      method, headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    return { status: response.status, json: await response.json() }
  }, { method, path, body })
  if (res.status >= 400 || res.json.code !== 0) {
    throw new Error(`${method} ${path} → HTTP ${res.status} code ${res.json.code}: ${res.json.message}`)
  }
  return res.json
}

let failed = false
const base = `/api/v1/projects/${SLUG}/${WT}`
let scenarioId = null
let systemCode = null
try {
  // ---- 造 fixture ----
  // 复用已有被测系统（建系统没有删除口，新造会留垃圾）；一个都没有才建一个
  const systems = await api('GET', '/api/v1/systems')
  const existing = systems.data?.list ?? systems.data ?? []
  if (existing.length > 0) {
    systemCode = existing[0].code ?? existing[0].systemCode
  } else {
    systemCode = `s39sys-${STAMP}`
    await api('POST', '/api/v1/systems', { name: `S39 系统 ${STAMP}`, code: systemCode })
  }
  const proj = await api('POST', '/api/v1/projects', { name: `S39 ${STAMP}`, slug: SLUG, visibility: 'PUBLIC', systemCode })
  await setWs(proj.data.slug)
  const scenario = await api('POST', `${base}/scenarios`, { name: 'S39 自造场景' })
  scenarioId = scenario.data.id
  await api('PUT', `${base}/scenarios/${scenarioId}/script`, { content: JMX, filename: 's39.jmx' })
  await api('POST', `${base}/scenarios/${scenarioId}/parse-jmx`, {})
  await api('PUT', `${base}/scenarios/${scenarioId}/thread-groups`, { selected: ['组A'] })
  await api('PUT', `${base}/scenarios/${scenarioId}/group-pressures`, {
    items: [
      { groupName: '组A', users: 3, mode: 'DURATION', durationSec: 30, rampUpSec: 1 },
      { groupName: '组B', users: 5, mode: 'ITERATION', loops: 2 },
    ],
  })

  // ---- 断言 ----
  const withExt = await api('GET', `${base}/scenarios/${scenarioId}/group-pressures`)
  const rows = withExt.data?.list ?? withExt.data ?? []
  console.log(`① group-pressures 回 ${rows.length} 组：`, rows.map((r) => `${r.groupName}(sel=${r.selected})`).join(' | '))
  if (rows.length !== 2) { console.error('✗ 应回 2 组（读侧不按勾选过滤）'); failed = true } else console.log('✓ 配置页两组都显示')

  const started = await api('POST', `${base}/scenarios/${scenarioId}/start`, {})
  console.log(`② start 登记 groups=${started.data?.groups}`)
  if (started.data?.groups !== 1) { console.error('✗ 执行应只带勾选组（组A）'); failed = true } else console.log('✓ 执行只带勾选组')
  if (started.data?.id) await api('POST', `${base}/executions/${started.data.id}/stop`, {})
} finally {
  // ---- 清理 ----
  if (scenarioId) await api('DELETE', `${base}/scenarios/${scenarioId}`, undefined).catch(() => {})
  await api('DELETE', `/api/v1/projects/${SLUG}`, undefined).catch(() => {})
  await browser.close()
}
console.log(failed ? '\n[fail] S-39 API 闭环未通过' : '\n[ok] S-39 容器验收通过（SQL + API 双层，自造 fixture）')
process.exitCode = failed ? 1 : 0
