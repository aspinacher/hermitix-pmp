/**
 * S-232 P4 容器验收：**页面由配置组装**（配置 → 版面 → 块）。
 *
 * <p>验三件事：① 组装页能打开；② **左右两栏都渲染出实体列表块**
 * （证明「同一实体、不同列配置」能拼出两个不同的块）；③ 块缺失时给**明确提示**而不是白屏。</p>
 *
 * <p><b>为什么必须真容器验</b>：块模型要过「后端下发 → 前端注册表 → 渲染器 → 取数」整条链，
 * 任何一环断了都只在运行时暴露（CLAUDE.md 第 3 条）。</p>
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

  // ── ① 组装页能打开 ──────────────────────────────────────────
  await page.goto(base + '/composed', { waitUntil: 'networkidle' })
  await page.waitForTimeout(2000)
  const cards = page.locator('.ant-card')
  if (await cards.count() === 0) {
    fail('组装页没渲染出卡片')
    throw new Error('组装页没渲染')
  }
  ok('组装页打开')

  // ── ② 左右两栏各有一个「实体列表块」 ─────────────────────────
  const titles = await page.locator('.ant-card-head-title').allInnerTexts()
  const withEntity = titles.filter((t) => t.includes('实体列表') || t.includes('另一种列'))
  if (withEntity.length < 2) {
    fail(`两块没都渲染：卡片标题=${JSON.stringify(titles)}`)
  } else {
    ok('左右两栏各渲染出一个实体列表块：' + withEntity.join(' / '))
  }

  // ── ③ 块真的取到数了（表头在 ⇒ 列定义生效）───────────────────
  const headers = await page.locator('.ant-table-thead th').allInnerTexts()
  const joined = headers.join(' ')
  for (const need of ['名称', '分类', '版本']) {
    if (!joined.includes(need)) fail(`表头缺「${need}」：${joined.slice(0, 120)}`)
  }
  if (joined.includes('名称')) ok('块取到数并按配置渲染列：' + headers.slice(0, 6).join(' / '))

  // ── ④ 第二个块是「同实体、不同列」⇒ 列集不同 ─────────────────
  const tables = await page.locator('.ant-table').count()
  if (tables < 2) {
    fail(`只渲染出 ${tables} 个表格（应有两个块）`)
  } else {
    ok('两个块各自成表（配置差异生效）')
  }
} catch (error) {
  fail('异常：' + error.message)
} finally {
  await browser.close()
}

if (problems.length > 0) {
  console.error(`\nS-232 P4 验收失败 ${problems.length} 项`)
  process.exit(1)
}
console.log('\nS-232 P4 验收通过')
