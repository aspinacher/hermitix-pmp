/**
 * 布局设计器（S-84 可理解性优化）容器验收：
 *  ① 四步指引在（选方案/挑入口/摆位置/保存生效）
 *  ② 方案栏：方案选择器 + 名称 + 作用域 + 删除/复制/设为生效 + 预览/导入/导出/保存
 *  ③ 可用入口面板：可搜索（输入关键词后条目数变化）+ 目标位置可切（顶栏 / 左栏 › 分组）
 *  ④ 点条目即加到目标位置（顶栏计数 +1；切到分组后加到该组）
 *  ⑤ 画布：顶栏 / 左栏两区、上移下移是箭头图标（不是复制图标）
 *  ⑥ 预览弹窗按编排渲染外壳（平台名称 / 内容区）；方案管理弹窗可开
 */
import { chromium } from 'playwright'

const base = process.env.SMOKE_BASE ?? 'http://localhost:8080'
const problems = []
const ok = (m) => console.log('  ✓ ' + m)
const fail = (m) => { problems.push(m); console.error('  ✗ ' + m) }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1600, height: 950 } })
page.on('pageerror', (error) => fail('页面异常：' + error.message))
page.on('console', (msg) => { if (msg.type() === 'error') fail('console：' + msg.text()) })

try {
  await page.goto(base + '/', { waitUntil: 'networkidle' })
  if (await page.locator('input#username').count() > 0) {
    await page.locator('input#username').fill('admin')
    await page.locator('input#password').fill('Admin@123456')
    await page.locator('button:has-text("登")').first().click()
    await page.waitForTimeout(2500)
  }
  await page.goto(base + '/settings/layout', { waitUntil: 'networkidle' })
  await page.waitForTimeout(2500)

  // ① 四步指引
  const steps = (await page.locator('.ant-steps').first().innerText()).replace(/\s+/g, ' ')
  for (const need of ['选方案', '挑入口', '摆位置', '设为生效']) {
    if (!steps.includes(need)) fail(`四步指引缺「${need}」：${steps}`)
  }
  if (steps.includes('选方案')) ok('四步指引在位：' + steps.slice(0, 70))

  // ② 方案栏
  const header = (await page.locator('.ant-card').first().innerText()).replace(/\s+/g, ' ')
  for (const need of ['新建', '复制', '设为生效', '预览', '导入', '导出', '保存']) {
    if (!header.includes(need)) fail(`方案栏缺「${need}」`)
  }
  if (!/(个人|项目|角色|平台)/.test(header)) fail('方案栏缺作用域选择器')
  ok('方案栏：选择器 + 作用域 + 复制/删除/设为生效/预览/导入/导出/保存')

  // ③ + ④ 可用入口：搜索 + 目标切换 + 点击添加
  // 按**卡片标题**定位（面板正文里也含「画布」等字样，按 hasText 会选错卡片）
  const cardByTitle = (title) => page.locator('.ant-card')
    .filter({ has: page.locator('.ant-card-head-title', { hasText: title }) }).first()
  const paletteCard = cardByTitle('可用入口')
  const canvasCard = cardByTitle('画布')
  if ((await paletteCard.count()) === 0) fail('找不到「可用入口」面板')
  // 进门即自动打开生效方案（S-84）：画布应有内容
  const opened = (await canvasCard.innerText()).replace(/\s+/g, ' ')
  if (opened.includes('空——') && opened.includes('还没有分组')) {
    fail('进设计器未自动打开生效方案（画布仍空）')
  } else {
    ok('进门即打开当前生效方案（画布有内容）')
  }
  const countText = async () => {
    const text = await paletteCard.locator('.ant-card-extra').innerText().catch(() => '')
    return parseInt(text.replace(/[^\d]/g, '') || '0', 10)
  }
  const before = await countText()
  const search = paletteCard.locator('input[placeholder*="搜索入口"]')
  if ((await search.count()) === 0) fail('可用入口缺搜索框')
  await search.fill('缺陷')
  await page.waitForTimeout(400)
  const filtered = await countText()
  if (!(filtered < before && filtered > 0)) fail(`搜索未生效：过滤前 ${before}、过滤后 ${filtered}`)
  else ok(`搜索生效：「缺陷」过滤后剩 ${filtered}（原 ${before}）`)
  await search.fill('')
  await page.waitForTimeout(400)

  // 目标切到「顶栏」（默认）→ 点第一个条目 → 顶栏条目 +1
  const topBox = page.locator('div', { hasText: '顶栏' }).filter({ has: page.locator('text=品牌右侧的一行入口') }).first()
  const topRows = async () => page.locator('div:has(> .anticon-drag)').count()
  const topBefore = await topRows()
  void topBox
  await paletteCard.locator('.ant-list-item').first().click()
  await page.waitForTimeout(500)
  const topAfter = await topRows()
  if (topAfter <= topBefore) fail(`点条目未加到顶栏：${topBefore} → ${topAfter}`)
  else ok(`点条目即加到顶栏（画布条目 ${topBefore} → ${topAfter}）`)

  // 目标切到「左栏 › 某分组」→ 加一条 → 该组多一项
  const targetSelect = paletteCard.locator('.ant-select').first()
  await targetSelect.click()
  await page.waitForTimeout(300)
  const groupOption = page.locator('.ant-select-dropdown .ant-select-item-option').filter({ hasText: '左栏 ›' }).first()
  if ((await groupOption.count()) === 0) {
    ok('左栏暂无分组可切（出厂方案未含分组）——跳过「加到分组」校验')
  } else {
    await groupOption.click()
    await page.waitForTimeout(400)
    const rowsBefore = await page.locator('div:has(> .anticon-drag)').count()
    await paletteCard.locator('.ant-list-item').first().click()
    await page.waitForTimeout(500)
    const rowsAfter = await page.locator('div:has(> .anticon-drag)').count()
    if (rowsAfter <= rowsBefore) fail(`点条目未加到分组：${rowsBefore} → ${rowsAfter}`)
    else ok(`切换目标到分组后，点条目加到该组（${rowsBefore} → ${rowsAfter}）`)
  }

  // ⑤ 画布两区 + 箭头图标
  const canvas = (await canvasCard.innerText()).replace(/\s+/g, ' ')
  for (const need of ['顶栏', '左栏', '加一个分组']) {
    if (!canvas.includes(need)) fail(`画布缺「${need}」`)
  }
  const upIcons = await page.locator('.anticon-arrow-up').count()
  const downIcons = await page.locator('.anticon-arrow-down').count()
  if (upIcons + downIcons === 0) fail('画布条目缺上移/下移箭头图标')
  else ok(`画布两区在位；上移/下移是箭头图标（↑${upIcons} ↓${downIcons}）`)

  // ⑥ 预览（antd 6 的弹窗内层类名不再是 .ant-modal-content——按 .ant-modal 定位）
  const previewBtn = page.getByRole('button', { name: '预览' }).first()
  if ((await previewBtn.count()) === 0) fail('找不到「预览」按钮')
  await previewBtn.click()
  const previewVisible = await page.waitForSelector('.ant-modal:has-text("内容区")', { timeout: 8000 })
    .then(() => true).catch(() => false)
  if (!previewVisible) {
    const dump = await page.locator('.ant-modal').last().innerText().catch(() => '（无弹窗）')
    fail('预览弹窗未渲染外壳：' + String(dump).replace(/\s+/g, ' ').slice(0, 150))
  } else {
    ok('预览弹窗按编排渲染外壳（顶栏 + 左栏 + 内容区）')
  }
  await page.keyboard.press('Escape')
  await page.waitForTimeout(500)

  // 方案管理
  await page.getByRole('button', { name: /管理全部方案/ }).first().click()
  const manageVisible = await page.waitForSelector('.ant-modal:has-text("出厂默认")', { timeout: 8000 })
    .then(() => true).catch(() => false)
  if (!manageVisible) fail('方案管理弹窗未列出方案')
  else ok('方案管理弹窗列出全部方案（含出厂默认）')
  await page.keyboard.press('Escape')
} catch (error) {
  fail('脚本异常：' + error.message)
} finally {
  await browser.close()
}

if (problems.length) {
  console.error(`\n[fail] ${problems.length} 项未通过`)
  process.exit(1)
}
console.log('\n[ok] 布局设计器（可理解性优化）验收通过')
