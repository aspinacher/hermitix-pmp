/**
 * S-172 回归（容器 e2e）：挡板脚本 IDE 的**交易树操作**。
 *
 * 用户 2026-11-01：「挡板ide的文件夹需要支持展开收起重命名删除等更多的功能」。
 * 改前：左树是手写 div——**不能折叠**（那对 ▾/▸ 是假箭头）、**不能重命名**、
 * 新建/删除用 `window.prompt` / `window.confirm` 原生弹窗（与平台风格不一致）。
 * 改后：左树换 antd `Tree`（自带展开收起），节点挂「⋯」菜单（重命名 / 复制 / 停用 / 删除），
 * 原生弹窗换成 Modal。
 *
 * 钉住：① 树结构 ② 折叠/展开真生效 ③ 全部收起/展开 ④ ⋯ 菜单项齐
 *      ⑤ 新建走 Modal ⑥ 重命名落到树上 ⑦ 复制出副本 ⑧ 删除走 Modal 确认 ⑨ 零报错
 *
 * 选择器要点：**交易节点 = 含 ⋯ 按钮的 `.ant-tree-treenode`**（文件节点没有该按钮），
 * 这是最稳的判据——不依赖文案也不依赖节点顺序。
 */
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const ADMIN = { username: process.env.ADMIN_USER ?? 'admin', password: process.env.ADMIN_PASSWORD ?? 'Admin@123456' }
const STAMP = Date.now()
const TXN = `s172-${STAMP}`

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })

const errors = []
page.on('pageerror', (e) => errors.push((e.stack || e.message).split('\n')[0]))
page.on('console', (m) => { if (m.type() === 'error') errors.push('[console] ' + m.text().slice(0, 140)) })

let failed = false
const check = (label, ok, detail) => {
  console.log(`${ok ? '✓' : '✗'} ${label}${detail ? '：' + detail : ''}`)
  if (!ok) failed = true
}

/** 交易节点 = 含「⋯」按钮的树节点（文件节点没有）。 */
const txnNodes = () => page.locator('.ant-tree-treenode').filter({ has: page.locator('button:has(.anticon-more)') })
const txnNodeNamed = (name) => txnNodes().filter({ hasText: name }).first()
const fileNodeCount = () => page.locator('.ant-tree').getByText('main.groovy').count()
/** 打开某交易节点的「⋯」菜单。 */
async function openMenu(name) {
  await txnNodeNamed(name).locator('button:has(.anticon-more)').first().click()
  await page.waitForTimeout(600)
}

await page.goto(`${SHELL}/`, { waitUntil: 'networkidle' })
await page.locator('input#username').fill(ADMIN.username)
await page.locator('input#password').fill(ADMIN.password)
await page.locator('button:has-text("登")').first().click()
await page.waitForTimeout(2500)

// 找一个实例，并确保它有一条交易（没有就造一条）
const SEED = `s172-seed-${STAMP}`
const inst = await page.evaluate(async (seed) => {
  const t = sessionStorage.getItem('hermitix-orbit.token')
  const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + t }
  const list = await (await fetch('/api/v1/mock-instances', { headers: h })).json()
  const first = (list.data?.list ?? list.data ?? [])[0]
  if (!first) return null
  const rules = await (await fetch(`/api/v1/mock-instances/${first.id}/rules`, { headers: h })).json()
  if ((rules.data?.list ?? rules.data ?? []).length === 0) {
    await fetch(`/api/v1/mock-instances/${first.id}/rules`, {
      method: 'POST', headers: h,
      body: JSON.stringify({ name: seed, method: 'GET', path: `/api/${seed}`,
        respStatus: 200, respBody: '{}', delayMs: 0, enabled: 1, orderIndex: 0 }),
    })
  }
  return first.id
}, SEED)
check('前置：有可用的挡板实例', inst !== null, `instance=${inst}`)

if (inst) {
  // try/finally：**中途失败也要清掉本条造的 fixture**——否则每挂一次就在（跨 deploy 的）库里留一条垃圾
  try {
  await page.goto(`${SHELL}/mock/ide/${inst}`, { waitUntil: 'networkidle' })
  await page.waitForTimeout(3000)

  // S-236 起树默认收起——本脚本断言的是展开态语义，进门先全部展开
  await page.locator('button:has-text("全部展开")').click()
  await page.waitForTimeout(700)

  // ① 树结构
  check('① 左树用了 antd Tree', (await page.locator('.ant-tree').count()) > 0)
  const txns = await txnNodes().count()
  check('① 树里有交易节点与文件节点', txns >= 1 && (await fileNodeCount()) > 0,
    `${txns} 个交易 / ${await fileNodeCount()} 个文件节点`)

  // ② 折叠 / 展开（点交易节点标题）
  const before = await fileNodeCount()
  await txnNodes().first().locator('.ant-tree-node-content-wrapper').first().click()
  await page.waitForTimeout(700)
  const collapsed = await fileNodeCount()
  await txnNodes().first().locator('.ant-tree-node-content-wrapper').first().click()
  await page.waitForTimeout(700)
  const expanded = await fileNodeCount()
  check('② 点交易节点可折叠（再点展开）', collapsed < before && expanded > collapsed,
    `展开 ${before} → 折叠 ${collapsed} → 展开 ${expanded}`)

  // ③ 全部收起 / 展开
  await page.locator('button:has-text("全部收起")').click()
  await page.waitForTimeout(700)
  const allCollapsed = await fileNodeCount()
  check('③ 「全部收起」生效', allCollapsed === 0, `剩 ${allCollapsed} 个文件节点`)
  await page.locator('button:has-text("全部展开")').click()
  await page.waitForTimeout(700)
  check('③ 「全部展开」生效', (await fileNodeCount()) > 0)

  // ④ ⋯ 菜单项
  await txnNodes().first().locator('button:has(.anticon-more)').first().click()
  await page.waitForTimeout(700)
  const menu = await page.locator('.ant-dropdown:not(.ant-dropdown-hidden)').innerText().catch(() => '')
  check('④ 「⋯」菜单含全部操作',
    /重命名/.test(menu) && /复制/.test(menu) && /停用|启用/.test(menu) && /删除/.test(menu),
    menu.replace(/\n+/g, ' / '))
  await page.keyboard.press('Escape')
  await page.waitForTimeout(500)

  // ⑤ 新建（走 Modal，不再 window.prompt）
  await page.locator('button:has-text("新建交易")').click()
  await page.waitForTimeout(800)
  check('⑤ 新建开的是 Modal（不是原生 prompt）', (await page.locator('.ant-modal').count()) > 0)
  await page.locator('.ant-modal input').first().fill(TXN)
  await page.locator('.ant-modal-footer .ant-btn-primary').click()   // antd 给两字按钮插空格，故不用 has-text
  await page.waitForTimeout(1800)
  check('⑤ 新交易出现在树上', (await txnNodeNamed(TXN).count()) > 0)

  // ⑥ 重命名
  await openMenu(TXN)
  await page.locator('.ant-dropdown:not(.ant-dropdown-hidden) .ant-dropdown-menu-item:has-text("重命名")').click()
  await page.waitForTimeout(800)
  await page.locator('.ant-modal input').first().fill(`${TXN}-改名`)
  await page.locator('.ant-modal-footer .ant-btn-primary').click()
  await page.waitForTimeout(1800)
  check('⑥ 重命名落到树上', (await txnNodeNamed(`${TXN}-改名`).count()) > 0)

  // ⑦ 复制
  await openMenu(`${TXN}-改名`)
  await page.locator('.ant-dropdown:not(.ant-dropdown-hidden) .ant-dropdown-menu-item:has-text("复制")').click()
  await page.waitForTimeout(1800)
  check('⑦ 复制出副本', (await txnNodeNamed(`${TXN}-改名-副本`).count()) > 0)

  // ⑧ 删除（走 Modal 确认）
  await openMenu(`${TXN}-改名-副本`)
  await page.locator('.ant-dropdown:not(.ant-dropdown-hidden) .ant-dropdown-menu-item:has-text("删除")').click()
  await page.waitForTimeout(800)
  check('⑧ 删除开的是 Modal（不是原生 confirm）', (await page.locator('.ant-modal').count()) > 0)
  await page.locator('.ant-modal-footer .ant-btn-primary').last().click()
  await page.waitForTimeout(1800)
  check('⑧ 副本已从树消失', (await txnNodeNamed(`${TXN}-改名-副本`).count()) === 0)

  } finally {
  // 清理：删掉本次造的两条（按名字精确匹配，不碰别人的）
  await page.evaluate(async ({ id, names }) => {
    const t = sessionStorage.getItem('hermitix-orbit.token')
    const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + t }
    const rules = await (await fetch(`/api/v1/mock-instances/${id}/rules`, { headers: h })).json()
    for (const r of rules.data ?? []) {
      if (names.includes(r.name)) {
        await fetch(`/api/v1/mock-instances/${id}/rules/${r.id}`, { method: 'DELETE', headers: h })
      }
    }
  }, { id: inst, names: [`${TXN}-改名`, SEED] })
  }
}

check('⑨ 零 console 报错', errors.length === 0, errors.slice(0, 2).join(' | ') || '无')

await browser.close()
console.log(failed ? '\n[fail] S-172 交易树操作回归未过' : '\n[ok] S-172 容器验收通过（折叠/展开 + 重命名 + 复制 + 删除 + 菜单）')
process.exitCode = failed ? 1 : 0
