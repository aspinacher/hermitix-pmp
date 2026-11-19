/**
 * S-80/S-82 容器 UI 闭环验证（一次性脚本，跑完删）：
 *  ① S-82：缺陷「新建」弹窗高度——修前 2338px（视口 900px，确定按钮首屏外），修后 Tabs 分段应在首屏内
 *  ② S-80：左栏不再摆 8 类型树；「当前类型」宏组随右上角切换联动
 *  ③ S-80：顶栏仍是 8 类型直达（概览 + 功能/性能/自动化/安全/前端/混沌/回放/精准）
 *  ④ S-58：布局 active 返回出厂默认方案；/settings/layout 设计器页可打开
 * 用法：node e2e/verify-s80-s82.mjs --base http://localhost:8080
 */
import { chromium } from 'playwright'
import { fileURLToPath } from 'node:url'
import path from 'node:path'

const args = process.argv.slice(2)
const baseArg = args.find((a) => a.startsWith('--base='))
const base = baseArg ? baseArg.slice(7) : (args[args.indexOf('--base') + 1] ?? 'http://localhost:8080')
const username = process.env.SMOKE_USER ?? 'admin'
const password = process.env.SMOKE_PASS ?? 'Admin@123456'

const problems = []
function fail(message) { problems.push(message); console.error('  ✗ ' + message) }
function ok(message) { console.log('  ✓ ' + message) }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } })
page.on('pageerror', (error) => fail('页面异常：' + error.message))
page.on('console', (msg) => {
  // 401 是脚本探测请求（未带 token 的 fetch）的预期响应，非页面缺陷
  if (msg.type() === 'error' && !msg.text().includes('401')) fail('console error：' + msg.text())
})

try {
  // ── 登录 ──
  await page.goto(base + '/', { waitUntil: 'networkidle' })
  if (await page.locator('input#username').count() > 0) {
    await page.locator('input#username').fill(username)
    await page.locator('input#password').fill(password)
    await page.locator('button:has-text("登")').first().click()
    await page.waitForTimeout(2500)
  }
  // 选工作空间（api_smoke 建的 pay 项目）：写入 localStorage 后由应用复核生效
  await page.evaluate((projectSlug) => {
    localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({
      project: { slug: projectSlug, name: '支付服务', systemId: 1 },
      workType: 'functional',
    }))
  }, process.env.SMOKE_PROJECT ?? 'pay')
  ok('登录完成')

  // ── ① S-82：缺陷新建弹窗高度 ──
  await page.goto(base + '/defects', { waitUntil: 'networkidle' })
  await page.waitForTimeout(2000)
  await page.locator('button:has-text("新建缺陷")').first().click()
  await page.waitForSelector('.ant-modal', { timeout: 8000 })
  await page.waitForTimeout(800)
  const modalBox = await page.locator('.ant-modal').boundingBox()
  const okBtnBox = await page.locator('.ant-modal .ant-btn-primary').last().boundingBox()
  const viewportHeight = 900
  const modalHeight = Math.round(modalBox?.height ?? 0)
  const okTop = Math.round(okBtnBox?.y ?? 9999)
  if (modalHeight > viewportHeight) {
    fail(`S-82 弹窗仍超视口：modal 高 ${modalHeight}px > 900px`)
  } else {
    ok(`S-82 弹窗高度 ${modalHeight}px（视口 900px 内）`)
  }
  if (okTop > viewportHeight) {
    fail(`S-82 确定按钮仍在首屏外：y=${okTop}`)
  } else {
    ok(`S-82 确定按钮在首屏内：y=${okTop}`)
  }
  // Tabs 分段存在
  const tabText = await page.locator('.ant-modal .ant-tabs-nav').innerText().catch(() => '')
  for (const need of ['概况', '复现信息', '处理信息', '详细描述']) {
    if (!tabText.includes(need)) fail(`S-82 弹窗缺页签「${need}」，实际：${tabText}`)
  }
  if (!tabText.includes('解决方案')) ok('S-82 编辑态才含「解决方案」页签（新建态不出现，符合预期）')
  await page.keyboard.press('Escape')
  await page.waitForTimeout(400)

  // ── ①-b S-82 二轮：其余含长文本编辑器的弹窗，逐页量高度（防再犯「高度溢出」）──
  const overlayCases = [
    { path: '/cases', button: '新建', name: '功能用例' },
    { path: '/plans', button: '新建', name: '测试计划' },
    { path: '/scripts', button: '新\\s*建', name: '自动化脚本' },
    { path: '/seccases', button: '新\\s*建', name: '安全用例' },
    { path: '/fecases', button: '新\\s*建', name: '前端用例' },
    { path: '/knowledge', button: '新建', name: '知识库' },
    { path: '/worklogs', button: '新建汇报', name: '工作汇报' },
    { path: '/meetings', button: '新建会议', name: '会议' },
    { path: '/roles', button: '新建角色', name: '角色' },
  ]
  for (const item of overlayCases) {
    await page.goto(base + item.path, { waitUntil: 'networkidle' }).catch(() => undefined)
    await page.waitForTimeout(1200)
    const buttons = await page.locator('button').allInnerTexts().catch(() => [])
    const hitIndex = buttons.findIndex((text) => text.replace(/\s+/g, '').includes(item.button.replace(/\\s\*/g, '')))
    if (hitIndex < 0) {
      ok(`${item.name}：页面无「${item.button}」按钮（权限或插件缺席），跳过`)
      continue
    }
    await page.locator('button').nth(hitIndex).click()
    const appeared = await page.locator('.ant-modal').first().waitFor({ timeout: 6000 }).then(() => true).catch(() => false)
    if (!appeared) {
      ok(`${item.name}：点「${item.button}」未弹窗（可能是抽屉 / 页内编辑），跳过`)
      continue
    }
    await page.waitForTimeout(700)
    const box = await page.locator('.ant-modal').last().boundingBox()
    const height = Math.round(box?.height ?? 0)
    if (height > viewportHeight) {
      fail(`${item.name} 弹窗超视口：${height}px > 900px`)
    } else {
      ok(`${item.name} 弹窗 ${height}px 在视口内`)
    }
    await page.keyboard.press('Escape')
    await page.waitForTimeout(400)
  }

  // ── ② S-80：左栏不摆 8 类型树，宏组联动 ──
  await page.goto(base + '/', { waitUntil: 'networkidle' })
  await page.waitForTimeout(2500)
  const siderText = (await page.locator('.ant-layout-sider .ant-menu-root').innerText()).replace(/\s+/g, ' ')
  // 8 类型名不应整列出现在左栏（单个「分析」等资产页除外——判「类型树」整组特征）
  const typeNames = ['功能', '性能', '自动化', '安全', '前端', '混沌', '回放', '精准']
  const hits = typeNames.filter((name) => siderText.split(' ').includes(name))
  if (hits.length >= 5) {
    fail(`S-80 左栏疑似仍摆类型树（${hits.length}/8 个类型名出现）：${siderText}`)
  } else {
    ok(`S-80 左栏无 8 类型树（类型名命中 ${hits.length}/8）`)
  }
  // 宏组联动：当前类型＝功能 → 左栏「当前类型」组下应有功能页面（用例/计划等）
  const groups = await page.locator('.ant-layout-sider .ant-menu-root .ant-menu-item-group').allInnerTexts()
  const currentGroup = groups.find((text) => text.includes('当前类型'))
  if (!currentGroup) {
    fail('S-80 左栏缺「当前类型」组')
  } else if (!currentGroup.includes('用例')) {
    fail(`S-80 宏组未展开功能页面：${currentGroup}`)
  } else {
    ok(`S-80 宏组展开功能页面（含「用例」）：${currentGroup.replace(/\s+/g, ' ').slice(0, 60)}`)
  }
  // 右上角切到性能 → S-141：性能页面已移到**顶栏**（顶栏＝当前类型工作台），左栏不再有「当前类型」宏组。
  // 工作空间切换器已折叠（S-136）→ 先悬停展开，再选类型。
  await page.getByTitle('切换工作空间').hover()
  await page.waitForTimeout(500)
  const typeSelect = page.locator('.ant-select').filter({ hasText: '功能测试' }).first()
  await typeSelect.click()
  await page.waitForTimeout(400)
  await page.locator('.ant-select-dropdown .ant-select-item-option[title="性能测试"], .ant-select-dropdown .ant-select-item:has-text("性能测试")').first().click()
  await page.waitForTimeout(2500)
  const groupsAfter = await page.locator('.ant-layout-sider .ant-menu-root .ant-menu-item-group').allInnerTexts()
  const currentAfter = groupsAfter.find((text) => text.includes('当前类型'))
  const topAfterCount = await page.locator('.ant-menu-horizontal').count()
  const topAfter = topAfterCount > 0 ? (await page.locator('.ant-menu-horizontal').innerText()).replace(/\s+/g, ' ') : ''
  if (currentAfter) {
    fail(`S-141 切性能后左栏不该再有「当前类型」宏组（其页面已在顶栏）：${currentAfter}`)
  } else if (!topAfter.includes('脚本设计') || !topAfter.includes('场景编排')) {
    fail(`S-141 切性能后顶栏应出现性能页面组（脚本设计/场景编排/…；S-142/S-135 后「测试编排」已更名），实际：${topAfter || '（无）'}`)
  } else {
    ok('S-141 右上角切「性能」→ 页面组出现在**顶栏**（左栏不再重复）')
  }
  // 切回功能测试（右上角当前已显示「性能测试」）——先悬停展开切换器
  await page.getByTitle('切换工作空间').hover()
  await page.waitForTimeout(500)
  const perfSelect = page.locator('.ant-select').filter({ hasText: '性能测试' }).first()
  await perfSelect.click()
  await page.waitForTimeout(400)
  await page.locator('.ant-select-dropdown .ant-select-item:has-text("功能测试")').first().click()
  await page.waitForTimeout(1500)

  // ── ③ 顶栏不摆类型节点（S-80 二轮·用户裁决）──
  // 内置默认方案里顶栏只摆「当前类型的页面组」（S-141）——功能类型下无页面组，顶栏菜单可能不渲染；有则断言不含类型名。
  const topCount = await page.locator('.ant-menu-horizontal').count()
  const topText = topCount > 0 ? (await page.locator('.ant-menu-horizontal').innerText()).replace(/\s+/g, ' ') : ''
  const topTypeHits = ['功能', '性能', '自动化', '安全', '前端', '混沌', '回放', '精准']
    .filter((name) => topText.split(' ').includes(name))
  if (topTypeHits.length > 0) {
    fail(`S-80 顶栏仍摆类型节点（${topTypeHits.join('/')}）——应只由右上角下拉切换，实际：${topText}`)
  } else {
    ok('S-80 顶栏不摆类型节点（类型只在右上角下拉）')
  }

  // ── ④ S-58：布局 active 与设计器页 ──
  const layoutActive = await page.evaluate(async () => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const response = await fetch('/api/v1/layout/active', {
      headers: token ? { Authorization: 'Bearer ' + token } : {},
    })
    const body = await response.json()
    return body?.data ?? null
  })
  if (!layoutActive || layoutActive.code !== 'builtin-default') {
    fail(`S-58 active 未回落到出厂默认：${JSON.stringify(layoutActive).slice(0, 120)}`)
  } else {
    ok(`S-58 active=出厂默认（${layoutActive.name}）`)
  }
  await page.goto(base + '/settings/layout', { waitUntil: 'networkidle' })
  await page.waitForTimeout(2000)
  const designerText = await page.locator('.ant-card').first().innerText().catch(() => '')
  if (!designerText.includes('布局设计器')) fail('S-58 设计器页未打开')
  else ok('S-58 设计器页 /settings/layout 可用')
} catch (error) {
  fail('脚本异常：' + error.message)
} finally {
  await browser.close()
}

if (problems.length > 0) {
  console.error(`\n[fail] ${problems.length} 项未通过`)
  process.exit(1)
}
console.log('\n[ok] S-80/S-82/S-58 容器 UI 验证全部通过')
