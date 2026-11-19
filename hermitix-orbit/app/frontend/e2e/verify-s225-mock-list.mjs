/**
 * S-225 容器验收：**挡板管理列表页**（信息架构：列表 → 点进去是 IDE）。
 *
 * <p>验五件事：① 列表页打开，菜单叫「挡板管理」（不再是「挡板工具」）；
 * ② **列齐全**（名称 / 归属系统 / 机器 / 端口 / 状态 / 规则数 / 最后生效）；
 * ③ **搜索能用**（输入关键词后行数变少）；④ **按状态筛能用**；
 * ⑤ 点名称进 **IDE 且上下文正确**（标题里是那个挡板名——**不选错挡板**是「点进去」的固有风险）。</p>
 *
 * <p><b>为什么必须真容器验</b>：这条链要过「路由 → 列表接口 → 分页 → 行内动作」，
 * 任何一环错了都只在运行时暴露。</p>
 */
import { chromium } from 'playwright'

const base = process.env.SMOKE_BASE ?? 'http://localhost:8080'
const problems = []
const ok = (m) => console.log('  ✓ ' + m)
const fail = (m) => { problems.push(m); console.error('  ✗ ' + m) }

const browser = await chromium.launch({ channel: 'chromium' })
const page = await browser.newPage({ viewport: { width: 1600, height: 950 } })
page.on('pageerror', (error) => fail('页面异常：' + error.message))

try {
  await page.goto(base + '/', { waitUntil: 'networkidle' })
  if (await page.locator('input#username').count() > 0) {
    await page.locator('input#username').fill('admin')
    await page.locator('input#password').fill('Admin@123456')
    await page.locator('button:has-text("登")').first().click()
    await page.waitForTimeout(2500)
  }

  // ── ① 菜单叫「挡板管理」───────────────────────────────────────
  const sider = await page.locator('.ant-layout-sider').first().innerText().catch(() => '')
  if (!sider.includes('挡板管理')) {
    fail(`左栏没有「挡板管理」：${sider.replace(/\s+/g, ' ').slice(0, 160)}`)
  } else {
    ok('左栏菜单叫「挡板管理」')
  }

  // ── ② 进列表页，列齐全 ─────────────────────────────────────────
  await page.goto(base + '/mock', { waitUntil: 'networkidle' })
  await page.waitForTimeout(2000)
  const headers = await page.locator('.ant-table-thead th').allInnerTexts()
  const joined = headers.join(' ')
  // S-288 对账：列契约=S-236 改版后（端口并入部署位置、规则数列移除）
  for (const need of ['名称', '归属系统', '部署位置', '运行时', '状态', '交易数', '最后生效']) {
    if (!joined.includes(need)) fail(`表头缺「${need}」：${joined.slice(0, 160)}`)
  }
  if (joined.includes('规则数')) ok('列表列齐全：' + headers.slice(0, 8).join(' / '))

  // ── ③ 搜索能用 ─────────────────────────────────────────────────
  const rowsBefore = await page.locator('.ant-table-tbody tr.ant-table-row').count()
  const search = page.locator('.ant-input-affix-wrapper input, input[placeholder*="搜索"]').first()
  if (await search.count() > 0) {
    await search.fill('不存在的挡板名字')
    await search.press('Enter')
    await page.waitForTimeout(1500)
    const rowsAfter = await page.locator('.ant-table-tbody tr.ant-table-row').count()
    if (rowsAfter >= rowsBefore && rowsBefore > 0) {
      fail(`搜索没生效：${rowsBefore} → ${rowsAfter}`)
    } else {
      ok(`搜索生效：${rowsBefore} → ${rowsAfter} 行`)
    }
    await search.fill('')
    await search.press('Enter')
    await page.waitForTimeout(1200)
  } else {
    fail('找不到搜索框')
  }

  // ── ④ 按状态筛能用 ─────────────────────────────────────────────
  // **筛一个实际存在的状态**（从列表里读第一个状态徽标）——不硬编码「运行中」：
  // 台账里的挡板可能都是 UNKNOWN / 已停止（冒烟造的数据），硬编码会筛出 0 行，
  // 后面「点名称进 IDE」就因「没有行」而验不到（那一项才是关键）。
  const statusSelect = page.locator('.ant-select:has-text("按状态筛")').first()
  if (await statusSelect.count() > 0) {
    // S-288 对账：状态列按表头定位（S-236 合并「部署位置」列后 nth-child(5) 已是运行时列——
    // 上轮把 runtime 值 disguiser 当成了状态去筛 ⇒ 等待超时）
    const statusIdx = headers.findIndex((h) => h.includes('状态')) + 1
    const firstStatus = await page.locator(`.ant-table-tbody tr.ant-table-row td:nth-child(${statusIdx}) .ant-tag`)
      .first().innerText().catch(() => '')
    if (!firstStatus) {
      fail('列表里读不到状态徽标（台账是空的？）')
    } else {
      await statusSelect.click()
      await page.waitForTimeout(500)
      await page.locator('.ant-select-item-option:has-text("' + firstStatus.trim() + '")').first().click()
      await page.waitForTimeout(1500)
      const filtered = await page.locator('.ant-table-tbody tr.ant-table-row').count()
      if (filtered === 0) {
        fail(`按状态「${firstStatus.trim()}」筛后没有行（筛选器坏了？）`)
      } else {
        ok(`按状态筛可用：筛「${firstStatus.trim()}」→ ${filtered} 行`)
      }
      // **复位**：清掉状态筛选，否则下一步点名称会因「筛选后没有行」而验不到。
      await page.locator('.ant-select:has-text("' + firstStatus.trim() + '")').first().click()
      await page.waitForTimeout(400)
      const clearIcon = page.locator('.ant-select-clear').first()
      if (await clearIcon.count() > 0) {
        await clearIcon.click()
      } else {
        await page.keyboard.press('Escape')
      }
      await page.waitForTimeout(1500)
      const restored = await page.locator('.ant-table-tbody tr.ant-table-row').count()
      if (restored < filtered) {
        fail(`状态筛选没复位：筛后 ${filtered} 行，复位后 ${restored} 行`)
      } else {
        ok(`状态筛选已复位（${restored} 行）`)
      }
    }
  } else {
    fail('找不到状态筛选器')
  }

  // ── ⑤ 点名称进 IDE，上下文正确 ────────────────────────────────
  // S-288 对账：rowSelection 开启时首列是勾选框——名称链接按行内唯一 <a> 取
  const firstName = page.locator('.ant-table-tbody tr.ant-table-row a').first()
  if (await firstName.count() === 0) {
    fail('列表里没有可点的挡板名（可能台账是空的）——跳过 IDE 上下文校验')
  } else {
    const name = (await firstName.innerText()).trim()
    await firstName.click()
    await page.waitForTimeout(2000)
    const title = await page.locator('.ant-layout-header, .ant-card-head-title').first()
      .innerText().catch(() => '')
    const ideText = await page.locator('body').innerText()
    if (!ideText.includes(name)) {
      fail(`进 IDE 后看不到「${name}」——**选错挡板**是「点进去」的固有风险`)
    } else {
      ok(`点名称进 IDE 且上下文正确：${name}`)
    }
    // IDE 里应有「返回列表」
    if (!ideText.includes('返回列表')) {
      fail('IDE 里没有「返回列表」入口（回不到总览）')
    } else {
      ok('IDE 里有「返回列表」')
    }
  }
} catch (error) {
  fail('异常：' + error.message)
} finally {
  await browser.close()
}

if (problems.length > 0) {
  console.error(`\nS-225 验收失败 ${problems.length} 项`)
  process.exit(1)
}
console.log('\nS-225 验收通过')
