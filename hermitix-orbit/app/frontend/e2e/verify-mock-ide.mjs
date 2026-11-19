/**
 * 挡板脚本 IDE（`/mock/ide`，S-93c）容器验收——**业务场景级**：
 * 建实例（API）→ 打开 IDE → 交易树出现 → 打开 main.groovy → 改脚本 → 保存（Ctrl+S 同）→
 * 打包断言「脚本原文进了交易组 zip」。跑完清理实例。
 *
 * 运行：`SHELL_URL=http://localhost:8080 node e2e/verify-mock-ide.mjs`
 */
import { chromium } from 'playwright'
import { inflateRawSync } from 'node:zlib'

/**
 * 读 zip 全部 entry（走中央目录——Java ZipOutputStream 是流式写、本地头里的 size 可能为 0，
 * 只读本地头会取错；中央目录里的 size/offset 才是准的）。返回 { entryName: 文本 }。
 */
function zipEntries(buf) {
  const SIG_EOCD = Buffer.from([0x50, 0x4b, 0x05, 0x06])
  const SIG_CEN = Buffer.from([0x50, 0x4b, 0x01, 0x02])
  const eocd = buf.lastIndexOf(SIG_EOCD)
  if (eocd < 0) throw new Error('不是 zip：找不到中央目录结尾记录')
  const count = buf.readUInt16LE(eocd + 10)
  let p = buf.readUInt32LE(eocd + 16)
  const out = {}
  for (let n = 0; n < count; n++) {
    if (!buf.slice(p, p + 4).equals(SIG_CEN)) throw new Error('中央目录条目签名不对')
    const method = buf.readUInt16LE(p + 10)
    const compSize = buf.readUInt32LE(p + 20)
    const nameLen = buf.readUInt16LE(p + 28)
    const extraLen = buf.readUInt16LE(p + 30)
    const commentLen = buf.readUInt16LE(p + 32)
    const localOff = buf.readUInt32LE(p + 42)
    const name = buf.slice(p + 46, p + 46 + nameLen).toString('utf8')
    const lNameLen = buf.readUInt16LE(localOff + 26)
    const lExtraLen = buf.readUInt16LE(localOff + 28)
    const dataStart = localOff + 30 + lNameLen + lExtraLen
    const data = buf.slice(dataStart, dataStart + compSize)
    out[name] = (method === 0 ? data : inflateRawSync(data)).toString('utf8')
    p += 46 + nameLen + extraLen + commentLen
  }
  return out
}

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const INSTANCE = `IDE冒烟挡板${STAMP % 100000}`
const TXN = `ide${STAMP % 100000}`
const SCRIPT = `void execute(request, response) {\n    response.status(201).body('{"from":"ide-${STAMP}"}')\n}`

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
const problems = []
page.on('console', (message) => {
  if (message.type() === 'error' && !/401|403/.test(message.text())) problems.push(`console: ${message.text()}`)
})
page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`))

let failed = false
let instanceId = null
try {
  await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
  await page.locator('input#username').fill(ADMIN.username)
  await page.locator('input#password').fill(ADMIN.password)
  await page.locator('button:has-text("登")').first().click()
  await page.waitForTimeout(2000)

  const api = async (method, path, body) => page.evaluate(async ({ method, path, body }) => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const res = await fetch(path, {
      method, headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
      body: body === undefined ? undefined : JSON.stringify(body),
    })
    return { status: res.status, json: await res.json() }
  }, { method, path, body })

  // 造 fixture：实例 + 一笔「配置版」交易（IDE 里改脚本使其转脚本版）。
  // nodeId=1：平台管理的实例必须指定部署机器（禁平台本机，S-94）
  const created = await api('POST', '/api/v1/mock-instances',
    { name: INSTANCE, httpPort: 11899, workDir: '/tmp/ide-smoke', nodeId: 1 })
  if (created.json.code !== 0) throw new Error(`建实例失败：${created.json.message}`)
  instanceId = created.json.data.id
  const rule = await api('POST', `/api/v1/mock-instances/${instanceId}/rules`,
    { name: TXN, method: 'GET', path: `/api/${TXN}`, respStatus: 200, respBody: '{}', enabled: 1 })
  if (rule.json.code !== 0) throw new Error(`建交易失败：${rule.json.message}`)

  // 打开 IDE（URL 带 instance/rule → 进门自动选中并打开脚本）
  await page.goto(`${SHELL}/mock/ide/${instanceId}?rule=${rule.json.data.id}`,
    { waitUntil: 'networkidle' })
  await page.waitForSelector('text=挡板脚本', { timeout: 20000 })
  console.log('✓ IDE 页渲染（挡板脚本）')

  // 交易树应有该交易与两个虚拟文件
  await page.waitForSelector(`text=${TXN}`, { timeout: 15000 })
  const hasScriptFile = await page.locator('text=main.groovy').first().isVisible()
  const hasMetaFile = await page.locator('text=transaction.yaml').first().isVisible()
  if (!hasScriptFile || !hasMetaFile) throw new Error('交易树下应同时有 main.groovy 与 transaction.yaml')
  console.log('✓ 交易树：交易 + 两个虚拟文件（main.groovy / transaction.yaml）')

  // 编辑器里写脚本（Monaco：点 view-lines 聚焦 → 全选删除 → insertText 灌入。
  // 用 insertText 而非 type：后者逐键敲会触发 Monaco 的自动补括号，脚本被插花）
  await page.waitForSelector('.monaco-editor .view-lines', { timeout: 15000 })
  await page.locator('.monaco-editor .view-lines').first().click()
  await page.waitForTimeout(200)
  await page.keyboard.press('Control+A')
  await page.keyboard.press('Delete')
  await page.keyboard.insertText(SCRIPT)
// Monaco autoClosingBrackets 会在 insertText 后补一个 }，退格删掉（读回实证：脚本末尾多 }）
await page.keyboard.press('Backspace')
  await page.waitForTimeout(400)

  // 保存（点顶栏「保存」；先确认已变脏——按钮 disabled 到 dirty 为止，点不动会静默超时）。
  // 注意 antd 会在两个汉字间插一个空格（文案实为「保 存」），故用正则而非等值匹配
  const saveButton = page.getByRole('button', { name: /保\s*存/ })
  await saveButton.waitFor({ state: 'attached' })
  const dirtyShown = await page.locator('text=•').first().isVisible().catch(() => false)
  if (!dirtyShown) throw new Error('编辑后未出现脏标记（•）——Monaco 没聚焦或 onChange 没连上')
  await saveButton.click()
  await page.waitForTimeout(2000)
  console.log('✓ 编辑 + 保存（脏标记已出现）')

  // 断言：库里已是脚本版，且打包带原文
  const rules = await api('GET', `/api/v1/mock-instances/${instanceId}/rules`)
  const saved = rules.json.data.find((row) => row.id === rule.json.data.id)
  if (!saved || saved.scriptMode !== 1 || !String(saved.scriptBody).includes(`ide-${STAMP}`)) {
    throw new Error(`保存未落库为脚本版：${JSON.stringify(saved)}`)
  }
  console.log('✓ 保存落库：scriptMode=1 且脚本原文在')

  const pack = await api('GET', `/api/v1/mock-instances/${instanceId}/package`)
  const entries = zipEntries(Buffer.from(pack.json.data.content, 'base64'))
  const mainGroovy = Object.entries(entries).find(([name]) => name.endsWith('/main.groovy'))?.[1] ?? ''
  if (!mainGroovy.includes(`from":"ide-${STAMP}`)) {
    throw new Error(`交易组 zip 的 main.groovy 里没有脚本原文（打包分叉未生效）：${mainGroovy}`)
  }
  console.log('✓ 打包：脚本原文进了交易组 zip')

  // transaction.yaml 视图：改 path 后保存 → 库里 path 变化
  await page.locator('text=transaction.yaml').first().click()
  await page.waitForTimeout(500)
  await page.locator('.monaco-editor .view-lines').first().click()
  await page.waitForTimeout(200)
  await page.keyboard.press('Control+A')
  await page.keyboard.press('Delete')
  await page.keyboard.insertText(`method: POST\npath: /api/${TXN}-v2\n`)
  await page.getByRole('button', { name: /保\s*存/ }).click()
  await page.waitForTimeout(2000)
  const after = await api('GET', `/api/v1/mock-instances/${instanceId}/rules`)
  const meta = after.json.data.find((row) => row.id === rule.json.data.id)
  if (meta?.path !== `/api/${TXN}-v2` || meta?.method !== 'POST') {
    throw new Error(`声明文件保存未写回：${JSON.stringify(meta)}`)
  }
  console.log('✓ transaction.yaml 视图：改声明 → 写回 method/path')
} catch (error) {
  console.error('✗', error.message)
  failed = true
} finally {
  if (instanceId) {
    await page.evaluate(async ({ id }) => {
      const token = sessionStorage.getItem('hermitix-orbit.token')
      await fetch(`/api/v1/mock-instances/${id}`, { method: 'DELETE', headers: { Authorization: 'Bearer ' + token } })
    }, { id: instanceId }).catch(() => {})
  }
  await browser.close()
}

if (problems.length) {
  console.log(`=== 控制台问题：${problems.length} 条 ===`)
  problems.slice(0, 5).forEach((item) => console.log('  ' + item))
  failed = true
} else {
  console.log('  控制台无告警')
}
console.log(failed ? '\n[fail] 挡板脚本 IDE 验收未通过' : '\n[ok] 挡板脚本 IDE 容器验收通过')
process.exitCode = failed ? 1 : 0
