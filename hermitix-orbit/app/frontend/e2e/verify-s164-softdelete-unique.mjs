/**
 * S-164 回归（容器 e2e）：软删释放唯一键——「删过的名能再用」。
 *
 * 背景（S-40 已裁定的修法，2026-10-31 落地）：唯一键不含 `is_deleted`，软删行继续占键 →
 * 同名再也建不回来，用户拿到泄漏库内部键名的 `1007 Duplicate entry`。
 * 修法＝**唯一键加 `is_deleted` ＋ 软删时把唯一字段改名** `<name>#deleted-<id>`（原名留 description 备查）。
 *
 * 三处同型缺陷一次修掉：便签墙（note_canvas）/ 资源池（perf_pool）/ 故障模板（chaos_fault_template）。
 * 每处都跑「建 → 删 → 重建同名」这条闭环。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const SLUG = `s164-${STAMP}`
const WT = 'performance'
const CHAOS = 'chaos'
const NAME = `s164-${STAMP}`

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()

const consoleErrors = []
page.on('console', (m) => { if (m.type() === 'error') consoleErrors.push(m.text()) })

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)

const setWs = (slug, type) => page.evaluate(({ slug, type }) => {
  localStorage.setItem('hermitix-orbit.workspace',
    JSON.stringify({ project: { slug, name: 'S164' }, workType: type }))
}, { slug, type })

const api = async (method, path, body) => page.evaluate(async ({ method, path, body }) => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const r = await fetch(path, {
    method,
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: r.status, json: await r.json() }
}, { method, path, body })

let failed = false
const check = (label, ok, detail) => {
  console.log(`${ok ? '✓' : '✗'} ${label}${detail ? '：' + detail : ''}`)
  if (!ok) failed = true
}

/** 跑一遍「建 → 删 → 重建同名」，返回是否三步都通。 */
async function reusabilityCycle(make, del) {
  const created = await make()
  if (created.json.code !== 0) return { created: false, recreated: false, msg: created.json.message }
  const first = created.json.data?.id
  const deleted = await del(first)
  if (deleted.json.code !== 0) return { created: true, recreated: false, msg: '删除失败：' + deleted.json.message }
  const again = await make()
  return {
    created: true,
    recreated: again.json.code === 0,
    msg: again.json.code === 0 ? `新 id=${again.json.data?.id}` : `重建失败：${again.json.message}`,
  }
}

try {
  const systems = await api('GET', '/api/v1/systems')
  const existing = systems.json.data?.list ?? systems.json.data ?? []
  let systemCode = existing[0]?.code
  if (!systemCode) {
    systemCode = `s164sys-${STAMP}`
    await api('POST', '/api/v1/systems', { name: `S164 系统 ${STAMP}`, code: systemCode })
  }
  await api('POST', '/api/v1/projects', {
    name: `S164 ${STAMP}`, slug: SLUG, visibility: 'PUBLIC', systemCode,
  })

  // ---- ① 便签墙（note_canvas，唯一键 user_id+name）----
  await setWs(SLUG, WT)
  const canvas = await reusabilityCycle(
    () => api('POST', '/api/v1/me/note-canvases', { name: NAME }),
    (id) => api('DELETE', `/api/v1/me/note-canvases/${id}`),
  )
  check('① 便签墙：建→删→同名可重建', canvas.recreated, canvas.msg)

  // ---- ② 资源池（perf_pool，唯一键 project_id+work_type+name）----
  const poolBase = `/api/v1/projects/${SLUG}/${WT}`
  const pool = await reusabilityCycle(
    () => api('POST', `${poolBase}/pools`, { name: NAME, scope: 'PROJECT' }),
    (id) => api('DELETE', `${poolBase}/pools/${id}`),
  )
  check('② 资源池：建→删→同名可重建', pool.recreated, pool.msg)

  // ---- ③ 故障模板（chaos_fault_template，唯一键 fault_type 全局）----
  await setWs(SLUG, CHAOS)
  const chaosBase = `/api/v1/projects/${SLUG}/${CHAOS}`
  const tplBody = {
    faultType: NAME, faultName: 'S164 故障', paramSchema: '{}',
    defaultSteadyState: '{}', description: 'S164 验证模板', enabled: true,
  }
  const tpl = await reusabilityCycle(
    () => api('POST', `${chaosBase}/chaos-fault-templates`, tplBody),
    (id) => api('DELETE', `${chaosBase}/chaos-fault-templates/${id}`),
  )
  check('③ 故障模板：建→删→同名可重建', tpl.recreated, tpl.msg)

  if (tpl.recreated) {
    // 模板是**全局库**（不按项目隔离），同一次 type 下未删的只得一条；
    // 被删那条带 #deleted-<id> 墓碑，仍按 is_deleted=0 过滤在列表外。
    const rows = await api('GET', `${chaosBase}/chaos-fault-templates`)
    const mine = (rows.json.data ?? []).filter((r) => r.faultType === NAME)
    check('③ 模板列表里同类型只剩新建那条', mine.length === 1, `同类型 ${mine.length} 条`)

    // 被删那条不得以「原名」出现在列表里
    const leaked = (rows.json.data ?? []).filter((r) => r.creator !== undefined
      && (r.description ?? '').includes('原故障类型'))
    check('③ 被删模板（带墓碑说明）不出现在列表', leaked.length === 0, `泄漏 ${leaked.length} 条`)
  }

  // ---- 反向确认：未删的重名仍应被拒（查重语义没被改坏）----
  await setWs(SLUG, CHAOS)
  const dup = await api('POST', `${chaosBase}/chaos-fault-templates`, tplBody)
  check('④ 未删的同名仍被拒（查重只看未删，没被改坏）', dup.json.code === 1001, `code=${dup.json.code} ${dup.json.message}`)
} finally {
  await api('DELETE', `/api/v1/projects/${SLUG}`, undefined).catch(() => {})
  await browser.close()
}

if (consoleErrors.length > 0) {
  console.error(`✗ 控制台报错 ${consoleErrors.length} 条：`, consoleErrors.slice(0, 3))
  failed = true
}

console.log(failed
  ? '\n[fail] S-164 未通过：软删行仍在占唯一键'
  : '\n[ok] S-164 容器验收通过（三处「删过的名能再用」+ 查重语义未坏）')
process.exitCode = failed ? 1 : 0
