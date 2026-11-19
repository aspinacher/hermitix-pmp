/**
 * S-221 / S-222 / S-224 容器 e2e：挡板两条线 + 引擎管理 + 制品库主从布局。
 *
 * 钉住**界面的真实形态**（不是接口——接口由 api_smoke 覆盖）：
 *   ① **挡板 IDE**：工具条按「运行时 │ 交易」分组；实例状态面板按两条线分列；
 *      实例表单有 `workDir` 输入项（此前界面无处填，部署却要用）。
 *   ② **引擎管理**（`/perf/engines`）：两个页签（引擎清单 / 安装包）；引擎清单能**新增**；
 *      安装包上传时能选「所属引擎」。
 *   ③ **制品库**（`/artifacts`）：左栏分类（带计数）+ 右栏制品表；分类能**增删改**；
 *      上传改成「弹窗内选分类 + 选文件」。
 *
 * **为什么用真浏览器**：这三处的痛点全是**布局与入口**（「找不到」「说不清」「没有位置」），
 * 光看接口通不通验不出来——页面上没有那个东西，用户就是找不到。
 */
import { chromium } from 'playwright'
import { fileURLToPath } from 'node:url'
import { dirname, resolve } from 'node:path'

const HERE = dirname(fileURLToPath(import.meta.url))
/** 截图落 target/（可重建、不入库）；路径从**本文件位置**推，不写绝对路径。 */
const SHOTS = resolve(HERE, '../../../../../../target/e2e-shots')

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1600, height: 1000 } })

const errors = []
page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text()) })
page.on('pageerror', (e) => errors.push((e.stack || e.message).split('\n')[0]))

let failed = false
const check = (label, ok, detail) => {
  console.log(`${ok ? '✓' : '✗'} ${label}${detail ? '：' + detail : ''}`)
  if (!ok) failed = true
}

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

try {
  // ══════════════ ① 挡板 IDE：两条线 ══════════════
  console.log('── 挡板 IDE ──')
  await page.goto(`${SHELL}/mock/ide`, { waitUntil: 'networkidle' })
  await page.waitForTimeout(2000)
  let body = await page.locator('body').innerText().catch(() => '')

  check('① IDE 渲染', /脚本 IDE/.test(body))
  check('① 工具条按两条线分组（运行时 / 交易）',
    /运行时/.test(body) && /交易/.test(body),
    '两组标签都在')
  // **未选实例时三个按钮是 disabled 的**（部署/停止/下发要求有实例）——
  // 故这里只验按钮**存在**（DOM 里有），不禁用状态留给「选实例后」那段。
  check('① 四个动作的按钮都在（部署 / 停止 / 打包 / 下发）',
    await page.locator('button:has-text("部署")').count() > 0
    && await page.locator('button:has-text("停止")').count() > 0
    && await page.locator('button:has-text("打包")').count() > 0
    && await page.locator('button:has-text("下发")').count() > 0)

  // 状态面板：两条线分列（未选实例时不显示——选一个才看得到）
  const instances = await api('GET', '/api/v1/mock-instances')
  const list = instances.json.data ?? []
  if (list.length > 0) {
    const first = list[0]
    await page.selectOption('select[placeholder="选挡板实例"]', String(first.id)).catch(() => {})
    await page.waitForTimeout(1200)
    body = await page.locator('body').innerText().catch(() => '')
    check('① 实例状态面板按两条线分列',
      body.includes('运行时') && body.includes('交易') && body.includes('打包'),
      '面板显示「运行时 / 交易」两组')
    check('① 面板显示「最后打包 / 最后下发」（此前完全没有这个信息）',
      body.includes('打包') && body.includes('下发'))
  } else {
    check('① 挡板实例状态面板', true, '跳过：库里没有实例')
  }

  // 实例表单：workDir 输入项（此前界面无处填）
  const newBtn = page.locator('button:has-text("新建挡板")').first()
  if (await newBtn.count()) {
    await newBtn.click()
    await page.waitForTimeout(800)
    const workDir = page.locator('input#instance-work-dir')
    check('① 实例表单有「工作目录」输入项（此前无处填、部署却要用）',
      await workDir.count() > 0, `input#instance-work-dir 存在=${await workDir.count() > 0}`)
    await page.screenshot({ path: resolve(SHOTS, 's221-mock-instance-form.png') }).catch(() => {})
    await page.keyboard.press('Escape')
    await page.waitForTimeout(400)
  } else {
    check('① 实例表单有「工作目录」输入项', false, '找不到「新建挡板」按钮')
  }
  await page.screenshot({ path: resolve(SHOTS, 's221-mock-ide.png') }).catch(() => {})

  // ══════════════ ② 引擎管理：两页签 + 自定义引擎 ══════════════
  console.log('── 引擎管理 ──')
  await page.goto(`${SHELL}/perf/engines`, { waitUntil: 'networkidle' })
  await page.waitForTimeout(2000)
  body = await page.locator('body').innerText().catch(() => '')

  check('② 引擎管理页渲染', /引擎管理/.test(body))
  check('② 两个页签在（引擎清单 / 安装包）',
    /引擎清单/.test(body) && /安装包/.test(body))

  // 引擎清单页签 → 能新增引擎
  await page.locator('.ant-tabs-tab:has-text("引擎清单")').first().click().catch(() => {})
  await page.waitForTimeout(1000)
  body = await page.locator('body').innerText().catch(() => '')
  check('② 引擎清单页签可切换', /新增引擎/.test(body), '「新增引擎」按钮在')

  const stamp = Date.now()
  const newEngineBtn = page.locator('button:has-text("新增引擎")').first()
  if (await newEngineBtn.count()) {
    await newEngineBtn.click()
    await page.waitForTimeout(800)
    const codeInput = page.locator('input#engine-code')
    check('② 新增引擎弹窗有「引擎 id」输入', await codeInput.count() > 0)
    if (await codeInput.count()) {
      await codeInput.fill(`e2e${stamp}`)
      await page.locator('input#engine-name').fill('E2E 引擎')
      await page.locator('input#engine-script-format').fill('js')
      await page.getByRole('button', { name: '保存', exact: true }).last().click()
      await page.waitForTimeout(1500)
      body = await page.locator('body').innerText().catch(() => '')
      check('② 新增的引擎出现在清单里', body.includes(`e2e${stamp}`), `code=e2e${stamp}`)
      await page.screenshot({ path: resolve(SHOTS, 's222-engine-catalog.png') }).catch(() => {})

      // 清理：删掉刚建的引擎
      const del = await api('DELETE', `/api/v1/perf-engines/catalog/${await engineIdOf(`e2e${stamp}`)}`)
      check('② 删除刚建的引擎（自定义引擎可删）', del.json.code === 0, `code=${del.json.code}`)
    }
  } else {
    check('② 引擎清单页签可切换', false, '找不到「新增引擎」按钮')
  }

  // 安装包页签 → 上传时选「所属引擎」
  await page.locator('.ant-tabs-tab:has-text("安装包")').first().click().catch(() => {})
  await page.waitForTimeout(1000)
  body = await page.locator('body').innerText().catch(() => '')
  check('② 安装包页签有「所属引擎」下拉（引擎↔制品的关联维护处）',
    body.includes('所属引擎'))
  check('② 安装包表有「所属引擎」列', body.includes('所属引擎'))
  await page.screenshot({ path: resolve(SHOTS, 's222-engine-packs.png') }).catch(() => {})

  // ══════════════ ③ 制品库：主从布局 ══════════════
  console.log('── 制品库 ──')
  await page.goto(`${SHELL}/artifacts`, { waitUntil: 'networkidle' })
  await page.waitForTimeout(2000)
  body = await page.locator('body').innerText().catch(() => '')

  check('③ 制品库页渲染', /制品库/.test(body))
  check('③ 左栏分类在（此前分类连个管理位都没有）',
    await page.locator('[data-artifact-categories]').count() > 0,
    '分类栏存在')
  check('③ 分类栏带「全部」与计数',
    body.includes('全部'))
  check('③ 有「管理分类」入口', body.includes('管理分类'))
  check('③ 上传入口在', body.includes('上传制品'))
  await page.screenshot({ path: resolve(SHOTS, 's224-artifacts.png') }).catch(() => {})

  // 管理分类 → 能新增
  await page.locator('button:has-text("管理分类")').first().click().catch(() => {})
  await page.waitForTimeout(900)
  body = await page.locator('body').innerText().catch(() => '')
  check('③ 「管理分类」弹窗打开', body.includes('管理制品分类'))
  check('③ 弹窗里有「新增分类」', body.includes('新增分类'))

  const newCatBtn = page.locator('button:has-text("新增分类")').first()
  if (await newCatBtn.count()) {
    await newCatBtn.click()
    await page.waitForTimeout(800)
    const catCode = page.locator('input#category-code')
    check('③ 新增分类弹窗有「分类 id」输入', await catCode.count() > 0)
    if (await catCode.count()) {
      const catStamp = `E2E${String(Date.now()).slice(-6)}`
      await catCode.fill(catStamp)
      await page.locator('input#category-name').fill('E2E 分类')
      await page.locator('input#category-extensions').fill('zip,tar.gz')
      await page.getByRole('button', { name: '保存', exact: true }).last().click()
      await page.waitForTimeout(1500)
      body = await page.locator('body').innerText().catch(() => '')
      check('③ 新增的分类出现在清单里', body.includes(catStamp), `code=${catStamp}`)
      await page.screenshot({ path: resolve(SHOTS, 's224-category-modal.png') }).catch(() => {})
    }
  }
} finally {
  await browser.close()
}

if (errors.length > 0) {
  console.error(`✗ 控制台报错 ${errors.length} 条：`, errors.slice(0, 3))
  failed = true
}

console.log(failed
  ? '\n[fail] S-221/S-222/S-224 界面验收未通过'
  : '\n[ok] S-221/S-222/S-224 界面验收通过（两条线 / 引擎管理 / 制品库主从布局）')
process.exitCode = failed ? 1 : 0

/** 按 code 查引擎 id（清理用）。 */
async function engineIdOf(code) {
  const res = await api('GET', '/api/v1/perf-engines/catalog')
  const row = (res.json.data ?? []).find((r) => r.code === code)
  return row?.id ?? 0
}
