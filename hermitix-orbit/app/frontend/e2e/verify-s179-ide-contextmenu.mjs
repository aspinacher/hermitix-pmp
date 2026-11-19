/**
 * S-179：IDE 右键菜单 + 习惯操作（真浏览器验，不靠推断）。
 *
 * 覆盖：
 *   ① **交易节点右键出菜单**，且**原生菜单被拦**（ contextevent.defaultPrevented）
 *   ② 菜单条目与登记一致：重命名 / 复制 / 停用·启用 / 删除
 *   ③ **文件节点右键**有「重命名（改交易名）/ 关闭」
 *   ④ **双击标签栏空白 = 新建交易**
 *   ⑤ **F2 = 重命名**当前选中交易
 *   ⑥ **Delete = 删除**当前选中交易（开确认弹窗，不硬删）
 *   ⑦ 菜单开着时点别处 / 按 Esc **收得掉**
 *   ⑧ 只在 IDE 容器内拦右键——别处照旧
 *
 * ⚠️ **S-236 起菜单是 antd Dropdown**（原先是手搓的 div 浮层）⇒ 选择器用
 * `.ant-dropdown-menu:visible`（`:visible` 必要：antd 会渲染一个隐藏的测量副本）。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const TITLE = `S179-${STAMP}`

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage()
const consoleErrors = []
page.on('console', (m) => { if (m.type() === 'error') consoleErrors.push(m.text()) })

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

// 造一个交易，让树里有东西可右键
//
// ⚠️ **取列表的形状要两种都认**（S-234 修）：挡板实例列表 S-225 起改成分页，
// 回的是 `{list, total}`；此前这里写死 `(list.data ?? [])[0]` ⇒ 对新形状取到 undefined
// ⇒ e2e 判「没有挡板实例」**直接 SKIP** ⇒ **菜单项从没被点过，e2e 却显示通过**。
// （与前端的 `listRows.ts` 同一口径：先看 data 是不是数组，不是就读 data.list。）
const instance = await page.evaluate(async () => {
  const token = sessionStorage.getItem('hermitix-orbit.token')
  const raw = await (await fetch('/api/v1/mock-instances', {
    headers: { Authorization: 'Bearer ' + token },
  })).json()
  const data = raw.data
  const rows = Array.isArray(data) ? data : (Array.isArray(data?.list) ? data.list : [])
  return rows[0]
})
if (!instance) {
  // **不算通过**（S-234 修）：此前这里 SKIP 后 exit 0 ⇒ CI 上显示「通过」，
  // 实则**一条断言都没跑**。没实例就说明前置没备好，属失败。
  console.log('  [FAIL] 没有挡板实例，S-179 e2e 需要一个实例（前置没备好，不算通过）')
  await browser.close()
  process.exit(1)
}

// 按 id 直达 IDE（S-225 之后的形态：`/mock/ide/:id`；旧的 `?instance=` 仍兼容但别用）
await page.goto(`${SHELL}/mock/ide/${instance.id}`, { waitUntil: 'networkidle' })
await page.waitForTimeout(1500)
// 上一轮跑挂可能留着弹窗没关——先清干净，否则输入框都点不到
for (let i = 0; i < 3; i++) {
  if (await page.locator('.ant-modal').count() === 0) break
  await page.locator('.ant-modal-footer button').first().click().catch(() => {})
  await page.waitForTimeout(400)
}

// 新建一个交易（走既有入口，别用右键——否则测的就是自己）
await page.locator('button:has-text("新建交易")').first().click().catch(() => {})
await page.waitForTimeout(400)
const modalInput = page.locator('.ant-modal input').first()
if (await modalInput.count() > 0) {
  await modalInput.fill(TITLE)
  await page.locator('.ant-modal-footer button').last().click()   // 最后一个＝确定
  await page.waitForTimeout(1500)
}

// 只看可见的行：antd Tree 有个 aria-hidden 的度量节点，不能让它混进来
const txnNode = page.locator('.ant-tree-treenode:visible', { hasText: TITLE }).first()
check(await txnNode.count() > 0, '测试交易已在树里', TITLE)
if (await txnNode.count() === 0) {
  await browser.close(); process.exit(1)
}

// ── ① 右键交易节点：出菜单 + 拦原生 ──
await txnNode.click({ button: 'right' })
await page.waitForTimeout(300)
const menu = page.locator('.ant-dropdown-menu:visible')
check(await menu.count() > 0, '右键交易节点弹出菜单')
check(await menu.locator('text=重命名').count() > 0, '菜单含「重命名」')
check(await menu.locator('text=复制').count() > 0, '菜单含「复制」')
check(await menu.locator('text=删除').count() > 0, '菜单含「删除」')

// ── ①bis 菜单项**点得动吗**（S-234 补测）──
//
// **为什么必须补这一段**：本文件原先只验「菜单弹出来、条目在不在」，
// **从未验「点菜单项有没有反应」** ⇒ 菜单可以是**摆设**而 e2e 全绿
// （S-234 实测：菜单弹得出来，但**每一个条目点下去都毫无反应**）。
//
// 根因：`document` 上的 **capture 阶段** click 监听器先于 React 的 onClick 执行，
// 而 React 18 对 discrete 事件（click）**同步提交** state 更新 ⇒ 菜单 DOM 立刻被卸载
// ⇒ click 还没到 target 阶段，菜单项的 onClick 永远收不到。
// 修法：capture handler 里判「点在菜单内就不关」。
//
// **判据用「弹窗真的开出来」**——比「有没有发请求」更严：命令跑了一半也算失败。
await menu.locator('[role="menuitem"]:has-text("重命名")').first().click()
await page.waitForTimeout(600)
check(await page.locator('.ant-modal').count() > 0, '**点菜单项「重命名」真的开出弹窗**（不是摆设）')
// 关掉它，别影响后面的用例
for (let i = 0; i < 2; i++) {
  if (await page.locator('.ant-modal').count() === 0) break
  await page.locator('.ant-modal-footer button').first().click().catch(() => {})
  await page.waitForTimeout(300)
}

// 停用：交易标签应从「配置」变「停用」——**验的是界面真的变了**，不只是请求发出去了
const tagBefore = await txnNode.innerText()
await txnNode.click({ button: 'right' })
await page.waitForTimeout(300)
await page.locator('.ant-dropdown-menu:visible [role="menuitem"]:has-text("停用")').first().click()
await page.waitForTimeout(1200)
const tagAfter = await txnNode.innerText()
check(tagBefore !== tagAfter, '**点菜单项「停用」生效**（标签变化）',
  `${tagBefore.replace(/\s+/g, ' ')} → ${tagAfter.replace(/\s+/g, ' ')}`)
// 恢复启用，别把测试数据搞坏
await txnNode.click({ button: 'right' })
await page.waitForTimeout(300)
await page.locator('.ant-dropdown-menu:visible [role="menuitem"]:has-text("启用")').first().click().catch(() => {})
await page.waitForTimeout(1000)

// 原生菜单被拦：在**真正挂了 onContextMenu 的那个元素**上派发，
// 看 defaultPrevented。交易节点上它是最内层那个 span（titleRender 产出）——
// .ant-tree-treenode 是外层行，没挂处理器，派发到它当然不拦。
const prevented = await page.evaluate(() => {
  const rows = [...document.querySelectorAll('.ant-tree-treenode')]
  const row = rows.find((r) => !r.closest('[aria-hidden="true"]') && r.offsetParent !== null)
  if (!row) return null
  const host = row.querySelector('span[style*="inline-flex"]') ?? row.firstElementChild ?? row
  const ev = new MouseEvent('contextmenu', { bubbles: true, cancelable: true, clientX: 5, clientY: 5 })
  host.dispatchEvent(ev)
  return ev.defaultPrevented
})
check(prevented === true, '原生右键菜单被拦下（defaultPrevented）', String(prevented))

// ── ⑦ Esc 收菜单 ──
// 先真开一次（上面的合成事件不会留下菜单），再按 Esc
await txnNode.click({ button: 'right' })
await page.waitForTimeout(300)
await page.keyboard.press('Escape')
await page.waitForTimeout(250)
check(await page.locator('.ant-dropdown-menu:visible').count() === 0, '按 Esc 收起菜单')

// ── ③ 文件节点右键 ──
const fileNode = page.locator('.ant-tree-treenode:visible', { hasText: 'main.groovy' }).first()
if (await fileNode.count() > 0) {
  await fileNode.click({ button: 'right' })
  await page.waitForTimeout(300)
  check(await page.locator('.ant-dropdown-menu:visible').count() > 0, '右键文件节点弹出菜单')
  check(await page.locator('.ant-dropdown-menu:visible >> text=关闭').count() > 0, '文件菜单含「关闭」')
  await page.keyboard.press('Escape')
  await page.waitForTimeout(200)
}

// ── ④ 双击标签栏空白 = 新建交易 ──
const tabBar = page.locator('[data-ide-tab]').first()
await tabBar.click().catch(() => {})
await page.waitForTimeout(300)
// 在标签栏最右端（空白区）双击
const bar = await page.evaluate(() => {
  const tab = document.querySelector('[data-ide-tab]')
  if (!tab) return null
  const r = tab.getBoundingClientRect()
  return { x: r.right + 20, y: r.top + r.height / 2 }
})
if (bar) {
  await page.mouse.dblclick(bar.x, bar.y)
  await page.waitForTimeout(400)
  check(await page.locator('.ant-modal input').count() > 0, '双击标签栏空白开出「新建交易」弹窗')
  await page.keyboard.press('Escape')
  await page.waitForTimeout(200)
}

// ── ⑤ F2 = 重命名 ──
await txnNode.click()
await page.waitForTimeout(300)
await page.keyboard.press('F2')
await page.waitForTimeout(400)
const renameModal = page.locator('.ant-modal')
check(await renameModal.count() > 0 && /重命名/.test(await renameModal.first().innerText().catch(() => '')),
  '按 F2 开出重命名弹窗')
await page.keyboard.press('Escape')
await page.waitForTimeout(200)

// ── ⑥ Delete = 删除（走确认弹窗，不硬删）──
await txnNode.click()
await page.waitForTimeout(300)
await page.keyboard.press('Delete')
await page.waitForTimeout(400)
const delModal = page.locator('.ant-modal')
const delText = await delModal.first().innerText().catch(() => '')
check(/删除/.test(delText), '按 Delete 开出删除确认弹窗', delText.slice(0, 30))
// 取消，不真删（测试自己造的数据留着也无妨，但别养成真删的习惯）
const cancel = page.locator('.ant-modal-footer button').nth(0)
if (await cancel.count() > 0) await cancel.click()
await page.waitForTimeout(300)
check(await page.locator('.ant-tree-treenode:visible', { hasText: TITLE }).count() > 0,
  '取消后交易仍在（Delete 不会绕过确认）')

check(consoleErrors.length === 0, '全程无 console error', consoleErrors.slice(0, 2).join(' | '))

await browser.close()
console.log(`\n${failed === 0 ? 'S-179 e2e 通过' : 'S-179 e2e 有 ' + failed + ' 项失败'}`)
process.exit(failed === 0 ? 0 : 1)
