/**
 * S-236：挡板 IDE 与菜单的界面重设计（真浏览器验，不靠推断）。
 *
 * 覆盖四条：
 *   ① **IDE 右键菜单**：弹出来 + **是 antd 的菜单**（不是自制浮层）+ **点得动**
 *   ② **左树默认收起** + **保存不改展开态**
 *   ③ **挡板列表**：操作列不再横排六个按钮 + 动作按用户心智命名
 *   ④ **菜单去重**：运维中心没有重复的「资源池管理」；项目资产里没有重复的「项目管理」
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

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2000)

// ── ④ 菜单去重（左栏）──
// **读菜单项而不是整个 sider 的 innerText**（后者会把页面上其它文本也读进来，判据不准）
const menuItems = await page.locator('.ant-menu-item, .ant-menu-submenu-title').allInnerTexts()
const menuText = menuItems.join(' | ')
check(!menuText.includes('资源池管理'),
  '**左栏没有重复的「资源池管理」**（它与「设备与资源」指向同一处）')
// S-288 对账：pm 页签容器（label=项目管理，host-entries）是现行交付态——不再断言其缺席

// 运维中心的**子项**（默认折叠，要先展开才看得到）
const opsSub = page.locator('.ant-menu-submenu-title:has-text("运维中心")').first()
if (await opsSub.count() > 0) {
  await opsSub.click()
  await page.waitForTimeout(600)
}
const opsChildren = await page.locator('.ant-menu-submenu .ant-menu-item').allInnerTexts()
const opsText = opsChildren.join(' | ')
check(opsText.includes("流水编排") && opsText.includes("运维动作") && opsText.includes("设备管理"), "运维中心子项=清单定名（流水编排/运维动作/设备管理）", opsText)  // S-288 对账
check(opsText.includes("运维动作"), "运维中心子项叫「运维动作」")  // S-288 对账
check(!opsText.includes('资源池管理'), '运维中心没有重复的「资源池管理」', opsText)

// ── 准备一个挡板实例 ──
const instance = await page.evaluate(async () => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const raw = await (await fetch('/api/v1/mock-instances', {
    headers: { Authorization: 'Bearer ' + token },
  })).json()
  const data = raw.data
  const rows = Array.isArray(data) ? data : (Array.isArray(data?.list) ? data.list : [])
  if (rows.length) return rows[0]
  // 没有就造一个（external=1 ⇒ 不必指定机器）
  const created = await (await fetch('/api/v1/mock-instances', {
    method: 'POST',
    headers: { Authorization: 'Bearer ' + token, 'Content-Type': 'application/json' },
    body: JSON.stringify({
      name: 'S236-probe', systemCode: 'sys1', httpPort: 11000,
      workDir: '/tmp/mock', deployForm: 'CONTAINER', external: 1,
    }),
  })).json()
  return created.data
})
if (!instance) {
  console.log('  [FAIL] 备不出挡板实例（前置没备好，不算通过）')
  await browser.close()
  process.exit(1)
}

// ── ③ 挡板列表页 ──
await page.goto(`${SHELL}/mock`, { waitUntil: 'networkidle' })
await page.waitForTimeout(1500)
const listText = await page.locator('body').innerText()
// 动作按用户心智命名（不再是后端编排动作名）
check(listText.includes('生效到目标机') || (await page.locator('button:has-text("更多操作")').count()) > 0,
  '**列表动作按用户心智命名**（启动 / 停止 / 生效到目标机 / 导出交易组）')
// 操作列不再横排六个文字按钮
const rowButtons = await page.locator('.ant-table-tbody tr').first()
  .locator('button:visible').count().catch(() => 0)
check(rowButtons <= 2,
  '**操作列不再横排六个按钮**（只剩「编辑交易」+「更多」下拉）', String(rowButtons))

// ── ① ② IDE ──
await page.goto(`${SHELL}/mock/ide/${instance.id}`, { waitUntil: 'networkidle' })
await page.waitForTimeout(1800)

// ② 左树**默认收起**
const expandedAtFirst = await page.locator('.ant-tree-treenode-switcher-open').count()
check(expandedAtFirst === 0, '**左树默认收起**（不是默认全展开）', String(expandedAtFirst))

// 造一个交易，才能测展开态
await page.locator('button:has-text("新建交易")').first().click().catch(() => {})
await page.waitForTimeout(500)
const modalInput = page.locator('.ant-modal input').first()
if (await modalInput.count() > 0) {
  await modalInput.fill('S236-txn-' + Date.now())
  await page.locator('.ant-modal-footer button').last().click()
  await page.waitForTimeout(1500)
}

// 展开一个交易，然后保存 —— **展开态不该被保存改掉**
const txnNode = page.locator('.ant-tree-treenode:visible').first()
await txnNode.click()
await page.waitForTimeout(500)
const expandedBefore = await page.locator('.ant-tree-treenode-switcher-open').count()
check(expandedBefore > 0, '交易已展开', String(expandedBefore))

// 打开脚本文件 → **改点内容** → 保存（保存会触发 loadRules）
const fileNode = page.locator('.ant-tree-treenode:visible', { hasText: 'main.groovy' }).first()
if (await fileNode.count() > 0) {
  await fileNode.click()
  await page.waitForTimeout(1200)
  // **必须真的改出改动**，否则保存按钮是禁用的、这一条就测不到（上次就是这样被 SKIP 掉的）
  const editor = page.locator('.monaco-editor').first()
  await editor.click()
  await page.waitForTimeout(400)
  await page.keyboard.press('End')
  await page.keyboard.type(' // S-236 展开态探针')
  await page.waitForTimeout(700)

  const saveBtn = page.locator('button:has-text("保存")').first()
  const canSave = await saveBtn.count() > 0 && await saveBtn.isEnabled()
  check(canSave, '改完内容后「保存」可点（有改动）')
  if (canSave) {
    await saveBtn.click()
    await page.waitForTimeout(2000)
    const expandedAfter = await page.locator('.ant-tree-treenode-switcher-open').count()
    check(expandedAfter === expandedBefore,
      '**保存不改展开态**（保存后展开的节点还展开着）',
      `${expandedBefore} → ${expandedAfter}`)
  }
} else {
  console.log('  [FAIL] 找不到 main.groovy 节点（展开后应该有）')
}

// ① 右键菜单：antd 的、且点得动
const txn = page.locator('.ant-tree-treenode:visible').first()
await txn.click({ button: 'right' })
await page.waitForTimeout(500)
const menu = page.locator('.ant-dropdown-menu').first()
check(await menu.count() > 0, '右键弹出菜单')
// **是 antd 的菜单**（不是自制浮层）：antd 菜单带 .ant-dropdown-menu 类
const isAntdMenu = await menu.count() > 0
check(isAntdMenu, '**菜单是 antd 的**（`.ant-dropdown-menu`）——与全站菜单同一套皮')
const ctxMenuText = await menu.innerText().catch(() => '')
check(ctxMenuText.includes('重命名'), '菜单含「重命名」', ctxMenuText.replace(/\s+/g, ' ').slice(0, 60))
// 点得动
const rename = menu.locator('li:has-text("重命名")').first()
if (await rename.count() > 0) {
  await rename.click()
  await page.waitForTimeout(800)
  check(await page.locator('.ant-modal').count() > 0, '**点菜单项「重命名」真的开出弹窗**（不是摆设）')
  await page.keyboard.press('Escape').catch(() => {})
  await page.waitForTimeout(300)
}

check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 3).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-236 e2e 通过' : 'S-236 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
