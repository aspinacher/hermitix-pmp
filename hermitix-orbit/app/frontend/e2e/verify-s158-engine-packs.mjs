/**
 * S-158 P1 回归（容器 e2e）：引擎安装包台账 + 匿名下载令牌。
 *
 * 背景（用户 2026-10-30）：「压测引擎需要实际部署」。方案见 08_设计文档/31_引擎部署.md。
 * P1 只做「台账 + 上传建令牌 + 引擎包页」（＝ S-34 那个 4 接口 0 页面的老缺口），
 * P2 才是真投放（两条内置运维动作 + lab_up 验收）。
 *
 * 钉住四条：
 *   ① 上传后能从列表看到（此前 4 个接口零页面，用户装完包看不见）
 *   ② 版本名由包内顶级目录识别，不用人填
 *   ③ **匿名端点**凭令牌取回字节，且与原包 sha256 一致（P2 投放命令靠这条）
 *      —— 端点是**制品库插件**的 `GET /api/v1/public/library/{token}`（S-166 曾把制品收敛到内核，
 *      2026-11-06 退出内核改做公共组件插件，路径一字未改；原先 perf 自持的
 *      `/public/engine-packs/{token}` 已删）。
 *   ④ 令牌形态非法 / 查不到要显式报错，不静默吐别的东西
 */
import { chromium } from 'playwright'
import { createHash } from 'node:crypto'
import { readFileSync, rmSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const HERE = dirname(fileURLToPath(import.meta.url))
/** 临时产物一律落 target/（可重建、不入库）；路径从**本文件位置**推，不写绝对路径。 */
const REPO_TARGET = resolve(HERE, '../../../../../../target')
const PACK = resolve(REPO_TARGET, 'e2e-s158-pack.zip')

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()

const errors = []
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()) })
page.on('pageerror', (e) => errors.push((e.stack || e.message).split('\n')[0]))

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)

const api = async (method, path, body) => page.evaluate(async ({ method, path, body }) => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const r = await fetch(path, {
    method,
    headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: r.status, json: await r.json() }
}, { method, path, body })

let failed = false
const check = (label, ok, detail) => {
  console.log(`${ok ? '✓' : '✗'} ${label}${detail ? '：' + detail : ''}`)
  if (!ok) failed = true
}

// 造一个最小 zip：包内顶级目录 fake-jmeter-<stamp>/，供「版本名从包里读」验证
const topDir = `fake-jmeter-${STAMP}`
let packBytes
try {
  const { execSync } = await import('node:child_process')
  execSync(
    `python -c "import zipfile,sys;z=zipfile.ZipFile(sys.argv[1],'w');z.writestr(sys.argv[2]+'/bin/jmeter','#!/bin/sh');z.close()" "${PACK}" "${topDir}"`,
    { encoding: 'utf8' },
  )
  packBytes = readFileSync(PACK)
  check('① 测试包已造好', packBytes.length > 0, `${packBytes.length} bytes，顶级目录 ${topDir}/`)
} catch (error) {
  check('① 测试包已造好', false, String(error).slice(0, 120))
  await browser.close()
  process.exitCode = 1
}

try {
  if (packBytes) {
    const b64 = packBytes.toString('base64')
    const sha = createHash('sha256').update(packBytes).digest('hex')

    // ---- ② 上传（原生 fetch + FormData，走 multipart）----
    const uploaded = await page.evaluate(async ({ b64, engineCode }) => {
      const bin = Uint8Array.from(atob(b64), (c) => c.charCodeAt(0))
      const form = new FormData()
      form.append('file', new Blob([bin], { type: 'application/zip' }), 'pack.zip')
      form.append('engineCode', engineCode)
      const token = sessionStorage.getItem('hermitix-orbit.token')
      const r = await fetch('/api/v1/perf-engines', {
        method: 'POST', headers: { Authorization: 'Bearer ' + token }, body: form,
      })
      return { status: r.status, json: await r.json() }
    }, { b64, engineCode: 'jmeter' })
    check('② 上传成功', uploaded.json.code === 0, `code=${uploaded.json.code} ${uploaded.json.message}`)
    check('② 版本名从包内顶级目录读出（不用人填）',
      uploaded.json.data?.version === topDir, `version=${uploaded.json.data?.version}`)

    const token = uploaded.json.data?.downloadToken
    check('③ 上传即发匿名下载令牌', typeof token === 'string' && /^[0-9a-f]{32}$/.test(token), `token=${token}`)

    // ---- ④ 列表能看到（此前 4 接口零页面）----
    const listed = await api('GET', '/api/v1/perf-engines')
    const found = (listed.json.data ?? []).find((r) => r.version === topDir)
    check('④ 列表含刚上传的包', Boolean(found), `共 ${(listed.json.data ?? []).length} 条`)

    // ---- ⑤ 匿名端点：不带 Authorization 也能下，且字节一致 ----
    // Playwright 的 evaluate 不直接回传 ArrayBuffer（会被序列化丢形状），故转 base64 再回
    const anon = await page.evaluate(async (tok) => {
      const r = await fetch(`/api/v1/public/library/${tok}`)
      const buf = await r.arrayBuffer()
      const bytes = new Uint8Array(buf)
      let bin = ''
      for (let i = 0; i < bytes.length; i += 1) { bin += String.fromCharCode(bytes[i]) }
      return { status: r.status, type: r.headers.get('content-type'), b64: btoa(bin) }
    }, token)
    const gotSha = createHash('sha256').update(Buffer.from(anon.b64, 'base64')).digest('hex')
    check('⑤ 匿名下载 HTTP 200', anon.status === 200, `status=${anon.status} type=${anon.type}`)
    check('⑤ 匿名下载字节与原包一致', gotSha === sha, `sha=${gotSha.slice(0, 12)}… vs ${sha.slice(0, 12)}…`)

    // ---- ⑥ 令牌不对要显式报错 ----
    const bad = await page.evaluate(() => fetch('/api/v1/public/library/short').then((r) => r.json()))
    check('⑥ 非法形态令牌被拦', bad.code !== 0, `code=${bad.code}`)
    const missing = await page.evaluate(() =>
      fetch('/api/v1/public/library/' + '0'.repeat(32)).then((r) => r.json()))
    check('⑥ 查不到的令牌回 1004', missing.code === 1004, `code=${missing.code}`)

    // ---- ⑦ 页面可达且渲染 ----
    await page.goto(`${SHELL}/perf/engines`, { waitUntil: 'networkidle' })
    await page.waitForTimeout(2000)
    const body = await page.locator('body').innerText().catch(() => '')
    check('⑦ 引擎管理页渲染', /引擎管理/.test(body))
    check('⑦ 页面上看得见刚上传的版本', body.includes(topDir))
    check('⑦ 引擎清单页签在（可自定义添加引擎）', /引擎清单/.test(body))

    // ---- 清理 ----
    if (found?.id) {
      const del = await api('DELETE', `/api/v1/perf-engines/${found.id}`)
      check('⑧ 删除接口可用', del.json.code === 0)
    }
  }
} finally {
  try { rmSync(PACK, { force: true }) } catch { /* 临时文件，删不掉不影响结论 */ }
  await browser.close()
}

if (errors.length > 0) {
  console.error(`✗ 控制台报错 ${errors.length} 条：`, errors.slice(0, 3))
  failed = true
}

console.log(failed
  ? '\n[fail] S-158 P1 未通过'
  : '\n[ok] S-158 P1 容器验收通过（台账 + 令牌 + 匿名下载字节一致）')
process.exitCode = failed ? 1 : 0
