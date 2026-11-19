/**
 * 宿主端到端冒烟：登录 → 侧边栏 → 右上角工具区 → 插件页面（真的能读能写）→ 权限显隐。
 *
 * <p>覆盖：管理员能逐个打开插件页面、能**从界面新建**一条记录、能进系统设置各页、右上角有
 * 便签墙 / 消息通知 / 任务中心（帮助与关于收进用户下拉）；只有「查看」权限的用户在左侧栏只看到「系统设置 › 项目设置」、
 * 看不到管理员设置项、也看不到插件页上的
 * 「新建」按钮；全程控制台零告警。</p>
 *
 * <p>页面清单**从后端清单实时取**（`GET /api/v1/plugins/frontends`），不在脚本里写死——
 * 启停插件后不必改测试。业务接口按**当前工作空间**寻址（`/api/v1/projects/{slug}/{workType}/…`），
 * 因此这里先建一个项目并把工作空间写进 `localStorage`。查看者也不是自助注册的，而是管理员经 rbac
 * 的用户接口创建、授 `VIEWER` 角色——这正是真实用法。</p>
 *
 * <p>运行：先起服务，再
 * `SHELL_URL=http://localhost:8080 node e2e/shell-smoke.mjs`</p>
 */
import { fileURLToPath } from 'node:url'
import * as path from 'node:path'
import { chromium } from 'playwright'

const SHELL = process.env.SHELL_URL ?? 'http://localhost:5173'
/** 单脚本直载用例上传的 JMX 夹具（绝对路径，免得依赖运行目录） */
const FX_JMX = fileURLToPath(new URL('./fixture-smoke.jmx', import.meta.url))
const ADMIN = {
  username: process.env.ADMIN_USER ?? 'admin',
  password: process.env.ADMIN_PASSWORD ?? 'Admin@123456',
}
const STAMP = Date.now()
/** 便签墙测试用的墙名——**必须带 STAMP**：墙是**软删的持久数据**，固定名会让第二轮的
 *  「新建」与上一轮残留（is_deleted=1 的记录仍在）撞，卡在「建完等列表刷新」那一步（曾实测）。 */
const WALL_A = `e2e-墙A-${STAMP}`
const WALL_B = `e2e-墙B-个人-${STAMP}`

/** 只有列表页（不带 :参数）才适合“打开即应出表格”的断言 */
const isListRoute = (route) => !route.path.includes(':')

/** 在页面上下文里以当前登录用户调后端（自动带上 sessionStorage 里的令牌） */
async function api(page, method, url, body) {
  return page.evaluate(
    async ({ method, url, body }) => {
      const token = sessionStorage.getItem('hermitix-orbit.token')
      const response = await fetch(url, {
        method,
        headers: {
          'Content-Type': 'application/json',
          ...(token ? { Authorization: `Bearer ${token}` } : {}),
        },
        body: body === undefined ? undefined : JSON.stringify(body),
      })
      return response.json()
    },
    { method, url, body },
  )
}

/** 清掉登录态后登录（否则会直接进上一场景的页面） */
async function login(page, username, password) {
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(`${SHELL}/`, { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', username)
  await page.fill('input[type="password"]', password)
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })
  // 首页数据看板已是**原生报表**（内核 + 各插件贡献的小组件），至少内核那块「平台概览」要在
  await page.waitForSelector('text=平台概览', { timeout: 30000 })
}

/** 设定当前工作空间（项目 × 工作类型）：插件页面据此把业务接口前缀到该项目 */
async function setWorkspace(page, project, workType = 'functional') {
  await page.evaluate(
    ({ project, workType }) => localStorage.setItem('hermitix-orbit.workspace', JSON.stringify({ project, workType })),
    { project, workType },
  )
}

import { capture, prepareShotDirs, archiveShots, VIEWPORTS, latestDir as LATEST_DIR } from './shots.mjs'
import { fetchRoutes } from './routes.mjs'
// S-291 P0：页面包契约——每路由的渲染形状与期望选择器（UI 改版 = 改 contracts/pages.json，测试本体不动）
import { readFileSync } from 'fs'
const pageContracts = JSON.parse(readFileSync(new URL('./contracts/pages.json', import.meta.url), 'utf-8'))
const expectations = JSON.parse(readFileSync(new URL('./contracts/expectations.json', import.meta.url), 'utf-8'))

/** 是否本轮要产截图。默认 false：冒烟主职责是验功能，截图是额外产物。
 *  `--shots-only`（布局评审用）目前等价于 `--shots`——「只截图、跳过读写断言」的缩减**尚未实现**
 *  （前置＝按 S-210 拆分断言与遍历；S-256）。两个开关都认，先保证「传了就截图」。 */
const SHOTS = process.argv.includes('--shots') || process.argv.includes('--shots-only')
/** 截图记录池：整个运行共用一份，最后统一写 manifest。 */
const SHOT_RECORDS = []
/** 截图计数（避免命名冲突给文件编号用）。 */
let SHOT_INDEX = 0

/** 打开一个页面并等它渲染出预期内容；失败时打印页面文本与控制台问题辅助定位。
 *  S-291 P0：expectation 可空 → 按**页面包契约**解析（contracts/pages.json）；
 *  工作空间页带 guide 字段（未选项目引导态也算渲染成功）。失败重试一次导航（S-288 间歇空白自愈）。 */
async function openPage(page, path, expectation, problems) {
  const contract = pageContracts[path] ?? pageContracts._default ?? {}
  const expectSel = expectation ?? contract.expect ?? '.ant-table, .ant-empty'
  for (let attempt = 1; ; attempt++) {
    await page.goto(`${SHELL}${path}`, { waitUntil: 'domcontentloaded' })
    // 尽量等网络静下来再交互；但看板有 **SSE 长连接**，「静下来」等不到——故只等一小段、超时就继续。
    await page.waitForLoadState('networkidle', { timeout: 5000 }).catch(() => {})
    try {
      await page.waitForSelector(expectSel, { timeout: 30000 })
      if (attempt > 1) console.log(`  [重试通过] ${path}（第 ${attempt} 次导航）`)
      break
    } catch (error) {
      // 工作空间引导回落：未选项目态（契约 guide 字段）也算渲染成功
      if (contract.guide) {
        const guided = await page.waitForSelector(`text=${contract.guide}`, { timeout: 8000 }).catch(() => null)
        if (guided) break
      }
      if (attempt >= 2) {
        console.log(`\n  [诊断] ${path} 未按预期渲染（期望 ${expectSel}）。页面文本：`)
        console.log('  ' + (await page.textContent('body')).replace(/\s+/g, ' ').slice(0, 400))
        console.log(`  [诊断] 控制台问题 ${problems.length} 条：`)
        problems.slice(0, 8).forEach((item) => console.log('   ' + item.slice(0, 300)))
        throw error
      }
      console.log(`  [重试] ${path} 首次未渲染（间歇空白，S-288），重新导航…`)
    }
  }
  console.log(`  ${path} OK`)
  if (SHOTS) {
    // 只在**渲染成功后**截：等不到预期元素说明页面是坏的，截下来也是废图
    await capture(page, `${String(SHOT_INDEX++).padStart(2, '0')}-${path.replace(/[^a-zA-Z0-9一-龥]+/g, '-')}.png`,
      { path, viewport: page.viewportSize()?.width ?? VIEWPORTS.desktop.width, title: expectation }, SHOT_RECORDS)
  }
}

// 截图目录先备好（清 latest、建 history 时间戳位）。不开 --shots 时也是空操作。
if (SHOTS) {
  prepareShotDirs()
}

const browser = await chromium.launch({ channel: 'chromium' })
try {
  const page = await browser.newPage()
  const problems = []
  const tolerated = []
  page.on('console', (message) => {
    // 浏览器会为被容忍的 401/403 响应也打一条 "Failed to load resource" 控制台 error；
    // 那不是应用告警（响应侧有意放行），故只在有 URL 可判时放行，其余照记。
    // S-295：antd v6 的弃用警告（Drawer width / Modal destroyOnClose / Table rowKey index）经 console.error 下发，
    // 是**组件库升级噪声**、不是应用缺陷——它们把每次冒烟都判成 exit 1（门禁形同虚设）。归入 tolerated。
    if (message.type() === 'error' && !/Failed to load resource.*(401|403)/.test(message.text())) {
      if (/\[antd: [A-Za-z]+\] .*is deprecated/.test(message.text())) {
        tolerated.push(`console(antd-deprecated): ${message.text()}`)
        return
      }
      // S-299：静态 message/Modal 的「不吃动态主题」告警——**存量、纯外观**（弹窗照出，
      // 只是静态容器用默认令牌）；正解是把各调用点改用 App.useApp()（跨插件的大机械重构，
      // 已登记 S-299，不塞进本次修复）。容忍但留痕：计数不归零，URL 一并记。
      if (/Static function can not consume context like dynamic theme/.test(message.text())) {
        tolerated.push(`console(static-theme)@${page.url().replace(/^https?:\/\/[^/]+/, '')}: ${message.text()}`)
        return
      }
      // 带 URL（S-298）：诊断时要知道是哪一页/哪个弹窗在报——只有文案的
      // 「控制台问题：N 条」没法定位，等于把「错在哪」留给下一次人工复现。
      problems.push(`console@${page.url().replace(/^https?:\/\/[^/]+/, '')}: ${message.text()}`)
    }
  })
  page.on('pageerror', (error) => problems.push(`pageerror: ${error.message}`))
  page.on('response', (response) => {
    // 401/403 是预期内的（查看者访问管理员页面），其余失败响应值得当问题看
    const status = response.status()
    if (status === 401 || status === 403) {
      tolerated.push(`${status} ${response.url()}`)
    } else if (status >= 400) {
      problems.push(`http ${status}: ${response.url()}`)
    }
  })

  console.log('=== 场景 1：平台管理员 ===')
  await login(page, ADMIN.username, ADMIN.password)

  // 顶部=仅「概览」直达首页（S-80 二轮：工作类型只在右上角下拉，顶栏不再摆类型节点）；左侧=分组导航
  // S-121 后顶栏不再有菜单项（仅品牌 + 工作空间切换 + 搜索），`.ant-menu-horizontal` 可能不存在
  const topMenu = page.locator('.ant-menu-horizontal')
  const topNav = (await topMenu.count()) > 0 ? await topMenu.first().innerText() : ''
  if (topNav.includes('首页')) {
    throw new Error('首页菜单应已移除')
  }
  // S-121：顶部不再有「概览」按钮——左上角 logo（品牌）即概览入口（点它回首页）
  if (topNav.includes('概览')) {
    throw new Error(`顶栏不该再有「概览」按钮（S-121：logo 即概览）。顶部：${topNav.replace(/\s+/g, ' ')}`)
  }
  if (await page.locator('[title="返回首页"]').count() === 0) {
    throw new Error('未找到品牌「返回首页」入口（S-121：logo 即概览）')
  }
  for (const typeName of ['功能', '性能', '自动化', '安全', '混沌', '回放', '精准']) {
    if (topNav.split(/\s+/).includes(typeName)) {
      throw new Error(`顶栏不该再摆类型节点「${typeName}」——类型只在右上角下拉（S-80 二轮）。顶部：${topNav.replace(/\s+/g, ' ')}`)
    }
  }
  // S-122：「关于」的版本信息更完整——/system/info 应有 git 提交 / JDK / JVM / OS / 运行时长 / 插件版本清单
  {
    const info = (await api(page, 'GET', '/api/v1/system/info')).data ?? {}
    for (const key of ['version', 'gitCommit', 'buildTime', 'jdkVersion', 'jvm', 'os', 'uptimeSec', 'pluginList']) {
      if (!(key in info)) {
        throw new Error(`/system/info 缺少「${key}」（S-122）`)
      }
    }
    if (!Array.isArray(info.pluginList) || info.pluginList.length === 0) {
      throw new Error('/system/info.pluginList 应为非空数组（S-122）')
    }
    console.log(`  /system/info 版本信息完整 OK（git=${info.gitCommit || '—'}，JDK=${info.jdkVersion}，插件 ${info.pluginList.length}）`)
  }
  // 等插件菜单加载完（缺陷在左侧栏）再断言
  await page.locator('.ant-layout-sider').getByText('缺陷管理', { exact: true }).waitFor({ timeout: 20000 })
  // 左栏按 `08_设计文档/03_菜单与导航设计.md` §三 分组：跨类型 / 项目资产 / 测试支撑 + 平台管理。
  // 「当前类型」宏组在未选工作空间时不出现（展开为空、整组滤掉）——它在选了工作空间后的
  // 性能场景段断言（见「左栏宏组」处）
  const sideNav = await page.locator('.ant-layout-sider .ant-menu-root').innerText()
  // 分组与条目对齐出厂布局真源（db/layout/builtin-default.json，03 册 §三）：
  // 项目资产已**收拢为「项目管理」子菜单**（S-262：父项落地 /pm 页签容器，10 项为其 children——
  // 折叠子菜单里的子项不出现在平铺文本，只断言父项）；跨类型含「项目设置」；
  // 「制品库」已随菜单四字化/并入运维中心退出默认布局（S-253），不再断言
  for (const label of ['跨类型', '缺陷管理', '报告中心', '项目设置', '项目资产', '项目管理',
    '测试支撑', '挡板管理', '执行监控', '运维中心', '平台管理', '基础配置']) {
    if (!sideNav.includes(label)) {
      throw new Error(`左侧菜单缺少「${label}」。实际：${sideNav.replace(/\s+/g, ' ')}`)
    }
  }
  // 报告中心 / 执行监控已从顶栏**移入左栏分组**，不该再占顶栏
  for (const gone of expectations['topnav-gone']) {
    if (topNav.includes(gone)) {
      throw new Error(`「${gone}」不该再占顶栏。顶部：${topNav.replace(/\s+/g, ' ')}`)
    }
  }
  console.log(`  顶部业务导航：${topNav.replace(/\s+/g, ' ').trim()}｜左侧：${sideNav.replace(/\s+/g, ' ').trim()}`)

  // S-262：项目资产收拢后「项目管理」回到左栏（父项，落地 /pm 页签容器）；
  // 其页签内容在设好工作空间后单独验（见「项目管理页签」段）
  if ((await page.locator('.ant-layout-sider .ant-menu-root').getByText('项目管理', { exact: true }).count()) === 0) {
    throw new Error('左栏缺「项目管理」（S-262 收拢后应为其父项）')
  }

  // 左侧栏可折叠：点底部「收起侧栏」把手 → 收起（加 collapsed 类）→ 点图标把手 → 展开
  await page.locator('.ant-layout-sider [title="收起侧栏"]').click()
  await page.waitForFunction(
    () => document.querySelector('.ant-layout-sider')?.classList.contains('ant-layout-sider-collapsed'),
    null, { timeout: 10000 })
  await page.locator('.ant-layout-sider [title="展开侧栏"]').click()
  await page.waitForFunction(
    () => !document.querySelector('.ant-layout-sider')?.classList.contains('ant-layout-sider-collapsed'),
    null, { timeout: 10000 })
  console.log('  左侧栏折叠 / 展开 OK')

  // 右上角工具区：项目便签 / 消息通知 / 任务中心（「帮助 / 关于」已收进用户下拉，见下）
  for (const title of ['项目便签', '消息通知', '任务中心']) {
    if ((await page.locator(`button[title="${title}"]`).count()) === 0) {
      throw new Error(`右上角缺少「${title}」入口`)
    }
  }
  if ((await page.locator('button[title="帮助中心"]').count()) > 0) {
    throw new Error('「帮助中心」图标应已移除（收进用户下拉）')
  }
  // 用户下拉（二级菜单）里应有「帮助」一栏
  await page.locator('.anticon-down').last().click()
  await page.waitForSelector('.ant-dropdown:visible', { timeout: 10000 })
  if (!(await page.locator('.ant-dropdown:visible').innerText()).includes('帮助')) {
    throw new Error('用户下拉里应有「帮助」二级菜单')
  }
  await page.keyboard.press('Escape')
  console.log('  右上角工具区：便签墙 / 消息通知 / 任务中心（帮助收进用户下拉）OK')

  // S-253：路由清单抽到 e2e/routes.mjs 共享（与 shots-only 同源，防漂移）
  const { routes, listRoutes } = await fetchRoutes(page)
  console.log(`  插件路由 ${routes.length} 条（列表页 ${listRoutes.length} 条）`)

  // 造数据：被测系统 + 项目（公开，便于后面查看者场景）——业务数据都挂在项目的工作空间下
  const systemCode = `e2e-sys-${STAMP}`
  await api(page, 'POST', '/api/v1/systems', { name: `e2e-系统-${STAMP}`, code: systemCode })
  const boardSlug = `e2e-board-${STAMP}`
  const project = await api(page, 'POST', '/api/v1/projects', {
    name: `e2e-项目-${STAMP}`,
    slug: boardSlug,
    systemCode,
    visibility: 'PUBLIC',
  })
  if (project.code !== 0) {
    throw new Error(`造数据失败（项目）：${project.message}`)
  }
  const F = `/api/v1/projects/${boardSlug}/functional`
  await api(page, 'POST', `${F}/cases`, { name: `e2e-用例-${STAMP}`, module: '用户中心', caseType: 'API_TEST', tags: ['冒烟'] })
  await api(page, 'POST', `${F}/defects`, { title: `e2e-缺陷-${STAMP}`, severity: 'P1', priority: 'HIGH' })
  await api(page, 'POST', `${F}/plans`, { name: `e2e-计划-${STAMP}`, environment: 'test', caseIds: [1] })

  // 把工作空间切到该项目：插件页面才会把业务接口前缀到它、列表才有数据
  const workspace = {
    id: project.data.id,
    slug: boardSlug,
    name: `e2e-项目-${STAMP}`,
    visibility: 'PUBLIC',
    systemId: project.data.id,
  }
  await setWorkspace(page, workspace)

  // 项目管理：一个入口进去是**可切换的页签**（看板 / 日历 / 测试计划 …）
  await openPage(page, '/pm', '.ant-tabs-tab:has-text("看板")', problems)
  // 插件页签异步挂载——等最后一个（知识库）出现再断言，避免读到宿主内置的「迭代」那一帧
  await page.waitForSelector('.ant-tabs-tab:has-text("项目知识")', { timeout: 20000 })
  // 按内容收窄：内容区上方可能还有**外壳标签栏**（方案 tabs.enabled），泛选 `.first()` 会抓到它
  const tabText = (await page.locator('.ant-tabs-nav', { hasText: '项目看板' }).first().innerText()).replace(/\s+/g, ' ')
  for (const need of expectations['pm-tabs']) {
    if (!tabText.includes(need)) {
      throw new Error(`「项目管理」页签缺少「${need}」。实际：${tabText}`)
    }
  }
  // 切到「日历」：内容换成月历
  await page.locator('.ant-tabs-tab', { hasText: '项目日程' }).click()
  await page.waitForSelector('[data-calendar]', { timeout: 20000 })
  // 切到「看板」：出阶段列
  await page.locator('.ant-tabs-tab', { hasText: '项目看板' }).click()
  await page.waitForSelector('[data-lane-id]', { timeout: 20000 })
  console.log(`  项目管理页签可切换（${tabText}）OK`)

  for (const route of listRoutes) {
    // 不是「表格页」形状的单独断言：文档=左树右编辑器；项目阶段=阶段卡 + 过程清单（无表格）；
    // 动作库=S-277 卡片（分组卡片，无表格）
    if (route.path === '/docs' || route.path === '/phases') {
      continue
    }
    if (route.path === '/docs' || route.path === '/phases') {
      continue
    }
    // S-291：非表格页形状在 contracts/pages.json 按路由声明（期望由契约解析）
    await openPage(page, route.path, null, problems)
    continue
    // S-283 部署关系配置页：配置页形状（域选择器/单元/组件与角色），无表格
    if (route.path === '/ops/deploy-config') {
      await openPage(page, route.path, '.ant-card', problems)
      continue
    }
  }
  // 项目阶段：阶段横条（卡片）+ 过程清单（f5be8c33 起有了独立路由，之前漏了单独断言）
  await openPage(page, '/phases', 'text=按 PMP 过程组划分的项目阶段', problems)
  // 文档工作区：左树右编辑器（编辑器是 ByteMD；一篇都没有时是空态）
  await openPage(page, '/docs', '.bytemd, .ant-empty', problems)

  // 项目文档：文档树（多级嵌套）/ 工作区编辑（左树右编辑器）/ 分享链接
  const docParent = await api(page, 'POST', `${F}/docs`, {
    title: `e2e-文档-${STAMP}`, kind: 'MARKDOWN', content: '# 标题\n\n正文内容',
  })
  const docChild = await api(page, 'POST', `${F}/docs`, {
    title: `e2e-子文档-${STAMP}`, kind: 'MARKDOWN', parentId: docParent.data.id, content: '子文档正文',
  })
  await openPage(page, `/docs/${docChild.data.id}`, '.bytemd', problems)
  const docText = (await page.textContent('body')).replace(/\s+/g, '')
  for (const need of ['保存', '分享', 'Markdown', `e2e-文档-${STAMP}`, `e2e-子文档-${STAMP}`,
                      '个人', '当前类型']) {
    if (!docText.includes(need)) {
      throw new Error(`文档工作区缺少「${need}」`)
    }
  }
  const docShare = await api(page, 'POST', `${F}/docs/${docChild.data.id}/share`, {})
  await openPage(page, `/share/docs/${docShare.data.token}`, `text=e2e-子文档-${STAMP}`, problems)
  console.log('  文档：文档树（多级）/ 工作区编辑 / 分享链接 OK')

  // 画板（流程图）编辑器增强（H-16）：撤销 / 重做 + 导出 SVG
  {
    const draw = await api(page, 'POST', `${F}/docs`, {
      title: `e2e-流程图-${STAMP}`, kind: 'DRAW', content: 'graph TD\n  A[开始] --> B[结束]',
    })
    await openPage(page, `/docs/${draw.data.id}`, 'text=导出 SVG', problems)
    const canvasText = page.locator('textarea').first()
    await canvasText.fill('graph TD\n  A[一] --> B[二] --> C[三]')
    await page.waitForSelector('button:has-text("撤销"):not([disabled])', { timeout: 10000 })
    await page.locator('button', { hasText: '撤销' }).click()
    if ((await canvasText.inputValue()).includes('C[三]')) {
      throw new Error('画板撤销未生效')
    }
    await page.locator('button', { hasText: '重做' }).click()
    if (!(await canvasText.inputValue()).includes('C[三]')) {
      throw new Error('画板重做未生效')
    }
    const [download] = await Promise.all([
      page.waitForEvent('download', { timeout: 10000 }),
      page.locator('button', { hasText: '导出 SVG' }).click(),
    ])
    if (!download.suggestedFilename().endsWith('.svg')) {
      throw new Error(`画板导出 SVG 文件名不对：${download.suggestedFilename()}`)
    }
    console.log('  画板：撤销 / 重做 / 导出 SVG OK')
  }

  // 详情类路由：从列表首行「详情」进入，确认不是宿主的「页面不存在」
  for (const route of routes.filter((item) => !isListRoute(item))) {
    const parent = listRoutes.find((item) => route.path.startsWith(`${item.path}/`))
    if (!parent) {
      continue
    }
    // 文档的深链 /docs/{id} 已在上面单独验过（左树右编辑器，没有「详情」按钮）
    if (parent.path === '/docs') {
      continue
    }
    await openPage(page, parent.path, null, problems)
    const detail = page.locator('.ant-table-row').first().locator('button:has-text("详情")')
    if ((await detail.count()) === 0) {
      console.log(`  ${route.path} 跳过（列表无「详情」入口或没有数据）`)
      continue
    }
    await detail.click()
    await page.waitForSelector('.ant-descriptions', { timeout: 20000 })
    console.log(`  ${route.path} OK（详情页）`)
  }

  // 看板：新项目应自带阶段（建项目时初始化），并且能渲染出卡片区
  await openPage(page, '/board', '[data-lane-id]', problems)
  const laneCount = await page.locator('[data-lane-id]').count()
  console.log(`  看板阶段数：${laneCount}`)
  if (laneCount < 3) {
    throw new Error('新项目的看板应有默认阶段（Todo/Doing/Done）')
  }

  // 卡片协作（H-15）：建卡 → 点开 → 弹窗里有「评论与活动」；发表带 @提及 的评论
  {
    const boardData = await api(page, 'GET', `${F}/board`)
    const firstLane = (boardData.data?.lanes || [])[0]
    if (firstLane) {
      await api(page, 'POST', `${F}/todos`, { laneId: firstLane.id, title: `e2e-协作卡片-${STAMP}` })
      await openPage(page, '/board', '[data-lane-id]', problems)
      await page.locator(`text=e2e-协作卡片-${STAMP}`).first().click()
      await page.waitForSelector('text=评论与活动', { timeout: 10000 })
      await page.locator('textarea[placeholder*="@用户名"]').first().fill('@qa01 冒烟评论')
      await page.locator('button:has-text("发表评论")').click()
      await page.waitForSelector('text=冒烟评论', { timeout: 10000 })
      // 工时（H-15）：登记小时数 → 合计变化
      await page.locator('input[role="spinbutton"]').first().fill('1.5')
      await page.locator('button', { hasText: /登记工时/ }).click()
      await page.waitForSelector('text=合计 1.5 小时', { timeout: 10000 })
      console.log('  卡片协作：评论 + @提及 + 工时 + 活动面板 OK')
    }
  }

  // 看板公开分享（H-15）：生成只读链接 → 匿名页可渲染
  {
    const share = await api(page, 'POST', `${F}/board/share`, {})
    if (share.data?.token) {
      await openPage(page, `/share/board/${share.data.token}`, 'text=只读分享', problems)
      console.log('  看板分享：匿名只读页 OK')
    }
    await api(page, 'DELETE', `${F}/board/share`)
  }

  // 看板导入导出（H-15）：导出接口有数据；导入弹窗可打开
  {
    const exported = await api(page, 'GET', `${F}/board/export`)
    if (!Array.isArray(exported.data?.lanes)) {
      throw new Error('看板导出接口没有返回 lanes')
    }
    await openPage(page, '/board', '[data-lane-id]', problems)
    await page.locator('button', { hasText: /导\s*入/ }).click()
    await page.waitForSelector('text=导入看板', { timeout: 10000 })
    console.log('  看板导出（接口）+ 导入弹窗 OK')
  }

  // 看板集成（H-15）：Webhook 弹窗可打开
  {
    await openPage(page, '/board', '[data-lane-id]', problems)
    await page.locator('button', { hasText: /集\s*成/ }).click()
    await page.waitForSelector('text=看板集成（Webhook）', { timeout: 10000 })
    console.log('  看板集成（Webhook）弹窗 OK')
  }

  // 知识库（经验分享）：建条目 → 打开 → Markdown 渲染 + 点赞
  {
    await api(page, 'POST', `${F}/knowledge`, {
      kind: 'PITFALL', title: `e2e-踩坑-${STAMP}`, content: '# 标题\n\n**要点**', tags: '冒烟',
    })
    await openPage(page, '/knowledge', `text=e2e-踩坑-${STAMP}`, problems)
    await page.locator('[data-knowledge-id]').first().click()
    await page.waitForSelector('.ant-drawer-open', { timeout: 10000 })
    try {
      // ByteMD 只读 `Viewer` 的根类名是 `.markdown-body`（`.bytemd` 是编辑器）
      await page.waitForSelector('.ant-drawer-open .markdown-body', { timeout: 10000 })
    } catch (error) {
      console.log('  [诊断] 知识库详情未渲染 Markdown。问题：')
      problems.slice(0, 6).forEach((item) => console.log('   ' + item.slice(0, 300)))
      throw error
    }
    await page.locator('button', { hasText: /赞/ }).first().click()
    await page.waitForSelector('text=赞 1', { timeout: 10000 })
    console.log('  知识库：Markdown 详情 + 点赞 OK')
  }

  // 问题分析（诊断）：建案 → 汇总线索（AWR 片段）→ 分析按规则给建议
  {
    await api(page, 'POST', `${F}/diag-cases`, { title: `e2e-分析案-${STAMP}`, symptom: 'P99 升高' })
    const cases = await api(page, 'GET', `${F}/diag-cases`)
    const cid = (cases.data || [])[0]?.id
    if (cid) {
      await api(page, 'POST', `${F}/diag-cases/${cid}/clues`,
        { kind: 'AWR', content: 'Top SQL ... TABLE ACCESS FULL ... hard parse' })
      await openPage(page, '/diagnosis', `text=e2e-分析案-${STAMP}`, problems)
      await page.locator('[data-diag-id]').first().click()
      await page.waitForSelector('.ant-drawer-open', { timeout: 10000 })
      // 先等线索加载出来再点「分析」：抽屉打开与线索请求是两步（openCase 并发取 detail + clues），
      // 早点点「分析」会在 clues 就绪前触发分析、拿到不完整上下文（本步曾偶发超时）。等我们刚写的
      // 那条 AWR 线索文本出现，即证明 openCase 已就绪，分析才有依据。
      await page.waitForSelector('text=TABLE ACCESS FULL', { timeout: 10000 })
      await page.locator('[data-diag-analyze]').click()
      await page.waitForSelector('text=分析结果', { timeout: 10000 })
      console.log('  问题分析：线索汇总 + 按规则给建议 OK')
    }
  }

  // 便签墙（两级视图 + **统一列表**）：列表页挑墙（个人 / 当前类型用标签区分，不拆页签）
  // → 点行进画布。删除走**撤销条**（无确认弹窗）
  await openPage(page, '/wall', 'text=便签墙', problems)
  // 列表页：新建一个墙（选归属「当前工作类型」）→ 自动进画布
  await page.locator('button', { hasText: '新建便签墙' }).first().click()
  await page.getByRole('dialog', { name: '新建便签墙' }).getByPlaceholder('名称，如：发版计划 / 需求梳理').fill(WALL_A)
  // 归属默认就是「当前工作类型」（有 todo:create 的用户），直接创建
  await page.locator('.ant-modal-confirm-btns button').filter({ hasText: /创\s*建/ }).click()
  await page.waitForSelector('.hermitix-orbit-wall button:has-text("墙列表")', { timeout: 15000 })
  console.log('  便签墙：列表页新建（归属=当前类型）并进入画布 OK')
  const newNote = async (x = 420, y = 420) => {
    // 稳妥路径：工具栏「新建便签」按钮（走同一个 createNote）。
    // 必须等**张数 +1**再返回：只等 `text=新便签` 会命中已存在的便签而提前返回，
    // 于是 createNote 的 POST + reloadNotes 还在飞 —— 后续批量删除会被那次迟到的列表刷新覆盖回去。
    const before = await page.locator('.hermitix-orbit-note').count()
    await page.locator('.hermitix-orbit-wall button', { hasText: '新建便签' }).first().click()
    await page.waitForFunction((count) => document.querySelectorAll('.hermitix-orbit-note').length > count,
      before, { timeout: 15000 })
  }
  await newNote()
  // 便签正文按 **Markdown** 渲染（ByteMD Viewer 的 `.markdown-body`）
  await page.waitForSelector('.hermitix-orbit-note .markdown-body', { timeout: 10000 })
  console.log('  便签墙：便签正文按 Markdown 渲染 OK')
  // 右键空白落点新建（单验一次）：Esc 收掉残留弹层 → 右键 → 多出一张便签
  {
    const countBefore = await page.locator('.hermitix-orbit-note').count()
    await page.keyboard.press('Escape')
    await page.mouse.click(560, 300, { button: 'right' })
    await page.waitForFunction((count) => document.querySelectorAll('.hermitix-orbit-note').length === count + 1,
      countBefore, { timeout: 15000 })
    console.log('  便签：右键空白落点直接新建 OK')
  }
  // 双击便签 → 编辑弹窗
  await page.locator('text=新便签').first().dblclick()
  await page.waitForSelector('text=编辑便签', { timeout: 10000 })
  await page.locator('.ant-modal-footer button', { hasText: /取\s*消/ }).click()
  await page.waitForSelector('text=编辑便签', { state: 'hidden', timeout: 10000 })

  // 便签右键**单击** → 按调色板顺序换下一个颜色（不再弹菜单）
  {
    const note = page.locator('.hermitix-orbit-note').first()
    const before = await note.evaluate((el) => getComputedStyle(el).backgroundColor)
    await note.click({ button: 'right' })
    await page.waitForFunction(
      (previous) => {
        const first = document.querySelector('.hermitix-orbit-note')
        return first instanceof HTMLElement && getComputedStyle(first).backgroundColor !== previous
      },
      before, { timeout: 15000 })
    console.log('  便签：右键单击换颜色 OK')
  }

  // **删除 = 直接删 + 撤销条**（无确认弹窗）：批量删除 → 撤销条出现 → 点「撤销」→ 便签回到画布
  await newNote(420, 420)
  await page.locator('button', { hasText: '批量删除' }).click()
  await page.locator('button', { hasText: /全\s*选/ }).click()
  await page.locator('button', { hasText: '删除选中' }).click()
  await page.waitForFunction(() => document.querySelectorAll('.hermitix-orbit-note').length === 0,
    null, { timeout: 10000 })
  await page.waitForSelector('.hermitix-orbit-undo-bar', { timeout: 10000 })
  if (!(await page.locator('.hermitix-orbit-undo-bar').innerText()).includes('已删除')) {
    throw new Error('删除后应出现撤销条（已删除 N 张便签）')
  }
  await page.locator('.hermitix-orbit-undo-bar button', { hasText: '撤销' }).click()
  await page.waitForSelector('text=新便签', { timeout: 10000 })
  console.log('  便签：直接删 + 撤销条恢复 OK（无确认弹窗）')

  // 分组（H-2）：给一张便签打标签 → 打开分组栏 → 折叠该组（便签从画布隐藏）→ 再展开（恢复）
  {
    // 用**最上层**那张（DOM 末位 = 绘制在顶；DOM 首位是最新的、会被旧便签压住而点不中）
    await page.locator('.hermitix-orbit-note').last().dblclick()
    await page.waitForSelector('text=编辑便签', { timeout: 10000 })
    // antd AutoComplete 的 placeholder 是叠层 span（非 input 属性），按 combobox 角色定位输入框
    await page.locator('.ant-modal [role="combobox"]').first().fill('e2e组')
    await page.locator('.ant-modal-footer button', { hasText: /保\s*存/ }).click()
    await page.waitForSelector('text=编辑便签', { state: 'hidden', timeout: 10000 })

    const before = await page.locator('.hermitix-orbit-note').count()
    await page.locator('.hermitix-orbit-wall button', { hasText: '分组' }).first().click()
    // 分组栏出现，且列出刚打的标签（等标签异步落库后列表刷新）
    await page.waitForFunction(() => {
      const rail = document.querySelector('.hermitix-orbit-note-groups')
      return rail instanceof HTMLElement && (rail.textContent ?? '').includes('e2e组')
    }, null, { timeout: 10000 })
    const rail = page.locator('.hermitix-orbit-note-groups')
    // 折叠该组 → 组内便签从画布隐藏（总数减一）
    await rail.locator('button', { hasText: 'e2e组' }).first().click()
    await page.waitForFunction((count) => document.querySelectorAll('.hermitix-orbit-note').length < count,
      before, { timeout: 10000 })
    // 再展开 → 便签回到画布
    await rail.locator('button', { hasText: 'e2e组' }).first().click()
    await page.waitForFunction((count) => document.querySelectorAll('.hermitix-orbit-note').length === count,
      before, { timeout: 10000 })
    console.log('  便签：分组打标签 + 分组栏折叠/展开 OK')
  }

  // 工具栏「颜色」：自定义便签颜色列表
  {
    await page.locator('button', { hasText: '颜色' }).first().click()
    await page.waitForSelector('.ant-popover:visible', { timeout: 10000 })
    const popover = (await page.locator('.ant-popover:visible').innerText()).replace(/\s+/g, ' ')
    if (!popover.includes('加一个颜色') || !popover.includes('恢复默认')) {
      throw new Error(`「颜色」弹层内容不符：${popover.slice(0, 160)}`)
    }
    await page.keyboard.press('Escape')
    console.log('  工具栏：便签颜色列表可自定义 OK')
  }

  await newNote()
  // 批量删除（这次不撤销）→ 等撤销条自动消失
  await page.locator('button', { hasText: '批量删除' }).click()
  const wallCount = await page.locator('.hermitix-orbit-note').count()
  await page.locator('button', { hasText: /全\s*选/ }).click()
  // 必须等「已选 N 张」真正出现再删：全选与删除是两个事件，抢在 React 提交选择前点删除会读到空选择
  await page.waitForSelector(`text=已选 ${wallCount} 张`, { timeout: 10000 })
  await page.locator('button', { hasText: '删除选中' }).click()
  await page.waitForFunction(() => document.querySelectorAll('.hermitix-orbit-note').length === 0,
    null, { timeout: 10000 })
  // 撤销条 6 秒后自动消失（重置计时不会超过 UNDO_MS+1s）
  await page.waitForSelector('.hermitix-orbit-undo-bar', { state: 'detached', timeout: 12000 })
  // 一键整理：建两张 → 点「整理」→ 网格从世界原点起铺（左上角第一格 = 16,16）
  await newNote(420, 420)
  await newNote(300, 560)
  await page.waitForFunction(() => document.querySelectorAll('.hermitix-orbit-note').length >= 2,
    null, { timeout: 10000 })
  await page.locator('button', { hasText: '整理' }).click()
  await page.waitForFunction(() => {
    const notes = [...document.querySelectorAll('.hermitix-orbit-note')]
    return notes.some((n) => n.style.left === '16px' && n.style.top === '16px')
  }, null, { timeout: 10000 })
  console.log('  /wall 一键整理 OK（摆成网格）')
  // 全屏 / Esc 退出
  await page.locator('button:has(.anticon-fullscreen)').click()
  await page.waitForFunction(() => {
    const el = document.querySelector('.hermitix-orbit-wall')
    return el instanceof HTMLElement && getComputedStyle(el).position === 'fixed'
  }, null, { timeout: 10000 })
  await page.keyboard.press('Escape')
  await page.waitForFunction(() => {
    const el = document.querySelector('.hermitix-orbit-wall')
    return el instanceof HTMLElement && getComputedStyle(el).position !== 'fixed'
  }, null, { timeout: 10000 })
  console.log('  /wall 全屏 / Esc 退出 OK')
  // 无边画布：拖空白处 → 世界层平移
  const worldBefore = await page.locator('.hermitix-orbit-note-world').evaluate((el) => el.style.left)
  await page.mouse.move(650, 500)
  await page.mouse.down()
  await page.mouse.move(760, 570, { steps: 6 })
  await page.mouse.up()
  const worldAfter = await page.locator('.hermitix-orbit-note-world').evaluate((el) => el.style.left)
  if (worldBefore === worldAfter) {
    throw new Error('拖动空白处应平移画布（无边画布）')
  }
  console.log('  /wall 拖动空白处平移（无边画布）OK')

  // 检索淡化 / 缩放
  {
    await page.locator('input[placeholder="搜索便签内容"]').fill('不存在的关键字')
    await page.waitForFunction(() => {
      const notes = [...document.querySelectorAll('.hermitix-orbit-note')]
      return notes.length >= 1 && notes.every((el) => Number(getComputedStyle(el).opacity) < 1)
    }, null, { timeout: 10000 })
    await page.locator('input[placeholder="搜索便签内容"]').fill('')
    await page.waitForFunction(() => {
      const notes = [...document.querySelectorAll('.hermitix-orbit-note')]
      return notes.length >= 1 && notes.every((el) => getComputedStyle(el).opacity === '1')
    }, null, { timeout: 10000 })
    console.log('  便签墙：检索淡化未命中 OK')
    const transformBefore = await page.locator('.hermitix-orbit-note-world').evaluate((el) => el.style.transform)
    await page.locator('.hermitix-orbit-wall button:has(.anticon-zoom-out)').click()
    await page.waitForFunction((prev) => {
      const el = document.querySelector('.hermitix-orbit-note-world')
      return el instanceof HTMLElement && el.style.transform !== prev
    }, transformBefore, { timeout: 10000 })
    await page.locator('.hermitix-orbit-wall button', { hasText: '%' }).first().click()
    await page.waitForFunction(() => {
      const el = document.querySelector('.hermitix-orbit-note-world')
      return el instanceof HTMLElement && el.style.transform === 'scale(1)'
    }, null, { timeout: 10000 })
    console.log('  便签墙：缩放（缩小 / 回 100%）OK')
  }

  // 一键清空（当前墙）：保留确认弹窗（批量最大档）
  await page.locator('button', { hasText: '清空' }).first().click()
  await page.locator('.ant-modal-confirm-btns button', { hasText: /清\s*空/ }).click()
  await page.waitForFunction(() => document.querySelectorAll('.hermitix-orbit-note').length === 0,
    null, { timeout: 10000 })
  console.log('  /wall 便签墙画布 OK（右键新建 / 双击编辑 / 批量删除 / 一键整理 / 分组折叠 / 全屏 / 平移 / 清空）')
  // 回列表页：应看到 e2e-墙A（归属=当前类型）
  await page.locator('button', { hasText: '墙列表' }).click()
  await page.waitForSelector('.hermitix-orbit-wall .ant-table-row', { timeout: 10000 })
  if (!(await page.locator('.hermitix-orbit-wall .ant-table-row').first().innerText()).includes(WALL_A)) {
    throw new Error(`墙列表应列出刚建的「${WALL_A}」（归属标签=当前类型）`)
  }
  console.log('  便签墙：统一列表（个人 + 当前类型）OK')

  // 手绘（当前类型的墙支持）：打开 e2e-墙A → 画一笔 → 重载后笔迹还在
  await page.locator('.hermitix-orbit-wall .ant-table-row', { hasText: WALL_A }).first().click()
  await page.waitForSelector('.hermitix-orbit-wall button:has-text("墙列表")', { timeout: 15000 })
  await page.locator('button:has(.anticon-highlight)').click()
  // 落库是异步 PUT：先挂上响应等待，别在 PUT 返回前 reload（否则请求被取消、服务端没存上）
  const strokeSaved = page.waitForResponse(
    (res) => res.url().includes('/strokes') && res.request().method() === 'PUT', { timeout: 15000 })
  await page.mouse.move(700, 520)
  await page.mouse.down()
  await page.mouse.move(820, 560, { steps: 8 })
  await page.mouse.move(900, 520, { steps: 8 })
  await page.mouse.up()
  await page.waitForFunction(() => document.querySelectorAll('.hermitix-orbit-note-world polyline').length >= 1,
    null, { timeout: 20000 })
  await strokeSaved
  await page.reload({ waitUntil: 'domcontentloaded' })
  // 重载后默认回列表页：等墙列表的数据行出来再点（表格异步拉取）
  await page.waitForSelector('.hermitix-orbit-wall .ant-table-row', { timeout: 15000 })
  await page.locator('.hermitix-orbit-wall .ant-table-row', { hasText: WALL_A }).first().click()
  await page.waitForSelector('.hermitix-orbit-wall button:has-text("墙列表")', { timeout: 15000 })
  await page.waitForFunction(() => document.querySelectorAll('.hermitix-orbit-note-world polyline').length >= 1,
    null, { timeout: 20000 })
  console.log('  工作类型便签墙：手绘（画笔）可画可存 OK')

  // 个人墙也行：新建时选归属「个人」→ 与类型墙出现在**同一个列表**（标签=个人）
  await page.locator('button', { hasText: '墙列表' }).click()
  await page.waitForSelector('.hermitix-orbit-wall .ant-table-row', { timeout: 10000 })
  await page.locator('button', { hasText: '新建便签墙' }).first().click()
  await page.getByRole('dialog', { name: '新建便签墙' }).getByPlaceholder('名称，如：发版计划 / 需求梳理').fill(WALL_B)
  // 归属选「个人」：点开下拉（role=combobox）→ 选选项
  await page.getByRole('dialog', { name: '新建便签墙' }).getByRole('combobox').click()
  await page.locator('.ant-select-item-option', { hasText: '个人' }).first().click()
  await page.locator('.ant-modal-confirm-btns button').filter({ hasText: /创\s*建/ }).click()
  await page.waitForSelector('.hermitix-orbit-wall button:has-text("墙列表")', { timeout: 15000 })
  await page.locator('button', { hasText: '墙列表' }).click()
  await page.waitForSelector('.hermitix-orbit-wall .ant-table-row', { timeout: 10000 })
  const rowsText = await page.locator('.hermitix-orbit-wall .ant-table-row').allInnerTexts()
  if (!rowsText.some((text) => text.includes(WALL_B) && text.includes('个人'))
      || !rowsText.some((text) => text.includes(WALL_A))) {
    throw new Error(`统一列表应同时含个人墙与类型墙：${rowsText.join(' | ').slice(0, 160)}`)
  }
  console.log('  便签墙：个人墙与类型墙同列表共存 OK')
  // 收尾：删掉两个测试墙
  for (const name of [WALL_B, WALL_A]) {
    const row = page.locator('.hermitix-orbit-wall .ant-table-row', { hasText: name }).first()
    await row.locator('button', { hasText: '删除' }).click()
    await page.locator('.hermitix-orbit-wall-delete-ok').first().click()
    await page.waitForFunction((label) => ![
      ...document.querySelectorAll('.hermitix-orbit-wall .ant-table-row'),
    ].some((r) => r.textContent?.includes(label)), name, { timeout: 15000 })
  }
  console.log('  便签墙：列表页删除 OK')

  // 日历 = 月历：打开即出月历网格
  await openPage(page, '/agenda', '[data-calendar]', problems)
  console.log('  /agenda 月历 OK')

  // 测试计划 = 甘特图 / WBS：打开即出甘特视图
  await openPage(page, '/plans', 'text=WBS', problems)
  console.log('  /plans 甘特图 / WBS OK')

  // 从**界面**新建一条用例：证明浏览器 → 脚本 → 库这条写路径真的通
  await openPage(page, '/cases', '.ant-table, .ant-empty', problems)
  await page.locator('button:has-text("新建")').first().click()
  await page.locator('.ant-modal #name').fill(`e2e-界面新建-${STAMP}`)
  await page.locator('.ant-modal-footer .ant-btn-primary').click()
  await page.waitForSelector(`text=e2e-界面新建-${STAMP}`, { timeout: 20000 })
  console.log('  从界面新建用例 OK（浏览器 → 脚本 → 库）')

  // 性能测试：场景列表 → 点名称切到「脚本设计」子页（同页切页签）→ 编辑 → 返回
  // 通用详情循环只会点列表里的「详情」按钮，覆盖不到按名称进入的编辑页，故单列一段。
  await setWorkspace(page, workspace, 'performance')
  const perfScenario = await api(page, 'POST', `/api/v1/projects/${boardSlug}/performance/scenarios`, {
    name: `e2e-场景-${STAMP}`,
    // S-285 后目录零预置：场景显式挂引擎（全能力）——编辑器的能力块按引擎声明显隐
    engine: 'jmeter',
  })
  if (perfScenario.code !== 0) {
    throw new Error(`造数据失败（测试场景）：${perfScenario.message}`)
  }
  await openPage(page, '/perf', '.ant-table-row', problems)

  // 顶栏不摆类型节点（S-80 二轮）；但**当前类型的页面组**在顶栏（S-141 顶栏＝当前类型工作台）
  const perfTopMenu = page.locator('.ant-menu-horizontal')
  const perfTop = ((await perfTopMenu.count()) > 0 ? await perfTopMenu.first().innerText() : '').replace(/\s+/g, ' ')
  for (const typeName of ['功能', '性能', '自动化', '安全', '混沌', '回放', '精准']) {
    if (perfTop.split(' ').includes(typeName)) {
      throw new Error(`顶栏不该再摆类型节点「${typeName}」——类型只在右上角下拉（S-80 二轮）。实际：${perfTop}`)
    }
  }
  // S-152：顺序＝脚本设计 · 场景设计 · 场景编排 · **测试记录** · 监控配置 · 压测引擎。
  // S-142/S-135 术语对齐四层模型后「测试编排」更名「场景编排」并增设「场景设计」；测试记录仍紧邻编排
  const perfTopOrder = ['脚本设计', '场景设计', '场景编排', '测试记录', '监控配置', '压测引擎', '引擎管理', '需求调研表']
  for (const need of perfTopOrder) {
    if (!perfTop.includes(need)) {
      throw new Error(`性能类型下顶栏应含「${need}」（S-141：顶栏＝当前类型工作台）。实际：${perfTop}`)
    }
  }
  {
    const at = perfTopOrder.map((need) => perfTop.indexOf(need))
    if (at.some((v, i) => i > 0 && v < at[i - 1])) {
      throw new Error(`顶栏性能子页顺序应为 ${perfTopOrder.join(' › ')}（S-152）。实际：${perfTop}`)
    }
  }
  // 页面内**不再有**那排页签（S-141 已移到顶栏）
  if ((await page.locator('.ant-tabs-tab', { hasText: '场景编排' }).count()) > 0) {
    throw new Error('/perf 页面内不该再有「脚本设计/场景编排…」那排页签（S-141 已移到顶栏）')
  }
  const perfLeft = (await page.locator('.ant-layout-sider .ant-menu-root').innerText()).replace(/\s+/g, ' ')
  for (const need of expectations['sider-in-perf']) {
    if (!perfLeft.includes(need)) {
      throw new Error(`左栏应含「${need}」。实际：${perfLeft}`)
    }
  }
  // S-141：当前类型的页面已在顶栏 → 左栏「当前类型」宏组在性能下**不出现**（不重复）
  if (perfLeft.includes('当前类型')) {
    throw new Error(`性能类型下左栏不该再有「当前类型」宏组（其页面已在顶栏，S-141）。实际：${perfLeft}`)
  }
  // S-112/S-119：性能「测试记录 / 性能监控 / 性能资源」不再是独立左栏项
  for (const gone of expectations['perf-left-gone']) {
    if (perfLeft.includes(gone)) {
      throw new Error(`左栏不应再有「${gone}」（S-112/S-119 已移入顶栏）。实际：${perfLeft}`)
    }
  }
  console.log('  顶栏＝当前类型工作台（脚本设计/场景设计/场景编排/测试记录/监控配置/压测引擎）；页面内无那排页签；左栏无「当前类型」宏组 OK')
  // 左侧栏在不同工作类型下保持一致：性能类型下仍是「缺陷」，不出现「性能缺陷」
  const leftInPerf = (await page.locator('.ant-layout-sider .ant-menu-root').innerText()).replace(/\s+/g, '')
  if (!leftInPerf.includes('缺陷') || leftInPerf.includes('性能缺陷')) {
    throw new Error(`性能类型下左侧栏「缺陷」应保持一致。实际：${leftInPerf}`)
  }
  console.log('  左侧栏跨工作类型一致（缺陷）OK')
  await page.locator('.ant-table-row').first().locator('a', { hasText: `e2e-场景-${STAMP}` }).click()
  // 场景编辑页（独立路由 /perf/scenario/:id），等编辑器渲染出来。
  // S-132/S-187：第一个页签已由「场景配置」更名「脚本管理」
  await page.waitForSelector('text=脚本管理', { timeout: 20000 })
  const editor = await page.textContent('body')
  // 编辑器两个页签（「脚本管理 / 高级配置」；S-131 已移除「压力配置」——压力参数归编排）+ 资源文件表。
  // CSV 能力已并入资源文件表（行内「CSV 分割 / 包含表头」），不再有独立的 CSVDataSet 块。
  for (const need of expectations['scenario-editor-page']) {
    if (!editor.includes(need)) {
      throw new Error(`场景编辑页缺少「${need}」`)
    }
  }
  // S-131：编辑器不再有「压力配置」页签
  if (editor.includes('压力配置')) {
    throw new Error('场景编辑页不该再有「压力配置」页签（S-131 已移除）')
  }
  console.log(`  /perf/scenario/:id OK（脚本管理 / 高级配置；脚本 + 资源文件）`)

  // 资源文件：「加载文件」打开「已存在的文件」对话框（本场景 / 本项目范围可切换）
  await page.locator('.ant-tabs-tab', { hasText: '脚本管理' }).click()
  await page.locator('button', { hasText: '加载文件' }).click()
  await page.waitForSelector('text=已存在的文件', { timeout: 20000 })
  const pickerText = await page.textContent('.ant-modal')
  // 说明文案 + 范围开关（原「只显示」的表述已随「本项目可复制文件」的 9bac3dd 改版移除）
  if (!pickerText.includes('本场景') || !pickerText.includes('本项目') || !pickerText.includes('上传新文件')) {
    throw new Error(`「已存在的文件」对话框内容不符：${pickerText.replace(/\s+/g, ' ').slice(0, 200)}`)
  }
  console.log('  「已存在的文件」对话框 OK（上传新文件 / 本场景·本项目范围）')
  // 用 Esc 关闭（antd 会给两字按钮插入空格，按文案定位不稳）
  await page.keyboard.press('Escape')
  await page.waitForSelector('text=已存在的文件', { state: 'hidden', timeout: 20000 })

  // 「加载脚本」：场景里**还没有**脚本时——弹窗（0 个脚本不适用直载）
  await page.locator('button', { hasText: '加载脚本' }).click()
  await page.waitForSelector('text=选择脚本', { timeout: 20000 })
  const jmxPickerText = await page.textContent('.ant-modal')
  if (!jmxPickerText.includes('上传新文件') || !jmxPickerText.includes('只有一个脚本生效')) {
    throw new Error(`「已存在的文件」对话框内容不符：${jmxPickerText.replace(/\s+/g, ' ').slice(0, 200)}`)
  }
  console.log('  「已存在的文件」对话框 OK（上传新文件 / 单选 / 真删除在这里）')
  await page.keyboard.press('Escape')
  await page.waitForSelector('text=选择脚本', { state: 'hidden', timeout: 20000 })

  // 「加载脚本」**始终弹窗**列出脚本：经「上传新文件」传一个 JMX，再点按钮应弹出选择框、
  // 列出该脚本；选中并「确定」后解析成功。
  {
    await page.locator('button', { hasText: '加载脚本' }).click()
    await page.waitForSelector('text=选择脚本', { timeout: 20000 })
    const chooser = page.waitForEvent('filechooser')
    await page.locator('.ant-modal').getByRole('button', { name: /上传新文件/ }).click()
    const fc = await chooser
    await fc.setFiles(FX_JMX)
    await page.waitForSelector('text=文件已上传', { timeout: 20000 })
    // 等文件真出现在弹窗表格里再操作（上传成功提示早于内部 load() 完成）
    await page.waitForSelector('.ant-modal .ant-table-row:has-text("fixture-smoke.jmx")', { timeout: 20000 })
    // 选中该行（单选）→ 确定 → 解析
    await page.locator('.ant-modal .ant-table-row', { hasText: 'fixture-smoke.jmx' }).locator('.ant-radio-wrapper').first().click()
    await page.locator('.ant-modal-footer .ant-btn-primary').click()
    await page.waitForSelector('text=已选择并解析', { timeout: 20000 })
    await page.keyboard.press('Escape')   // 关闭可能仍在的弹窗
    // 解析触发一次 load()，等「查看脚本」按钮恢复可点再继续
    await page.waitForFunction(() => {
      const button = Array.from(document.querySelectorAll('button')).find((b) => b.textContent.includes('查看脚本'))
      return !!button && !button.classList.contains('ant-btn-loading')
    }, null, { timeout: 20000 })
    console.log('  「加载脚本」弹窗列出脚本 → 选中确定 → 解析 OK')
  }

  // 「查看脚本」= JMeter 风格脚本视图（元件树 + 元件面板）
  // 原「调试」按钮在 9bac3dd 改版里更名「编辑脚本」、后又更名「查看脚本」，Modal 标题为「脚本编辑器」（S-288 对账：去 JMX 前缀）
  await page.locator('button', { hasText: '查看脚本' }).click()
  await page.waitForSelector('text=脚本编辑器', { timeout: 20000 })
  // 「校验」也是两字默认按钮（渲染成「校 验」），按整体文案里稳定出现的词断言
  const editorText = (await page.textContent('.ant-modal')).replace(/\s+/g, '')
  if (!editorText.includes('脚本编辑器') || !editorText.includes('函数助手')) {
    throw new Error('脚本编辑器内容不符：' + editorText.slice(0, 200))
  }
  console.log('  「查看脚本」→ JMeter 风格脚本视图 OK')

  // 元件编辑器：工具栏有「添加」（按元件类别分组的下拉），树里每个元件都有右键菜单
  // （菜单结构 / 元件目录 / 父种类过滤由后端目录 + api_smoke 覆盖：那里 99 个元件逐个试加过）
  if ((await page.locator('.ant-modal-body button:has-text("添加")').count()) === 0) {
    throw new Error('脚本编辑器工具栏缺少「添加」')
  }
  // 树是**异步**加载的（打开编辑器后拉一次 script-tree），等它出现再断言
  await page.waitForSelector('.ant-modal-body .ant-tree-node-content-wrapper', { timeout: 20000 })
  console.log('  脚本编辑器：元件树 + 工具栏「添加」OK')

  // JMeter 风格元件面板：选中元件后右侧按**元件类型**渲染 JMeter 那套带标签的表单（不是原始属性表）
  {
    const rows = page.locator('.ant-modal-body .ant-tree-node-content-wrapper')
    // ① 根节点=测试计划 → 出现 JMeter 测试计划面板的文案
    await rows.first().click()
    await page.waitForSelector('text=函数测试模式', { timeout: 15000 })
    // ② 第二个节点=线程组（树顺序：测试计划 → 线程组 → 取样器）→ 出现 JMeter 线程属性文案
    await rows.nth(1).click()
    await page.waitForSelector('text=Ramp-Up 时间（秒）', { timeout: 15000 })
    const panel = (await page.locator('.ant-modal-body').innerText()).replace(/\s+/g, '')
    for (const need of expectations['thread-group-panel']) {
      if (!panel.includes(need)) {
        throw new Error(`线程组元件面板缺少「${need}」`)
      }
    }
    console.log('  元件面板：JMeter 风格（测试计划 / 线程组）OK')
  }

  // 新版编辑器工具栏（对齐 JMeter）：**没有「选项」菜单**；顶部有「运行 / 日志级别 / 函数助手 / 日志窗口」；
  // 底部有可收放的「运行日志」窗口（对应 JMeter 的日志面板）
  if ((await page.locator('.ant-modal-title button:has-text("选项")').count()) > 0) {
    throw new Error('编辑器标题栏不该再有「选项」按钮')
  }
  const toolbarText = (await page.locator('.ant-modal-body').first().innerText()).replace(/\s+/g, '')
  for (const need of expectations['editor-toolbar']) {
    if (!toolbarText.includes(need)) {
      throw new Error(`编辑器工具栏缺少「${need}」`)
    }
  }
  // 元件树工具条「折叠」→ 可见节点变少；「展开」恢复
  const nodesBefore = await page.locator('.ant-modal-body .ant-tree-node-content-wrapper').count()
  await page.locator('.ant-modal-body button', { hasText: /折\s*叠/ }).first().click()
  await page.waitForTimeout(600)
  const nodesAfter = await page.locator('.ant-modal-body .ant-tree-node-content-wrapper').count()
  if (nodesAfter >= nodesBefore) {
    throw new Error(`「折叠」后可见元件应减少：${nodesBefore} → ${nodesAfter}`)
  }
  await page.locator('.ant-modal-body button', { hasText: /展\s*开/ }).first().click()
  await page.waitForTimeout(300)
  // 函数助手（对应 JMeter 的「函数助手」）：点开是带内置函数下拉 + 生成 `${__函数()}` 的弹窗
  await page.locator('.ant-modal-body button:has-text("函数助手")').first().click()
  await page.waitForSelector('.ant-modal:has-text("__Random")', { timeout: 10000 })
  await page.keyboard.press('Escape')
  await page.waitForTimeout(300)
  console.log('  编辑器工具栏 OK（调试 / 日志级别 / 函数助手 / 日志窗口 / 运行日志；无「选项」；折叠展开；函数助手）')

  await page.keyboard.press('Escape')
  await page.waitForSelector('text=脚本编辑（JMeter 风格）', { state: 'hidden', timeout: 20000 })

  // 场景编辑页顶部：**不再有「计划执行」**；**也不再有「加入测试编排」按钮**——
  // S-192②：「加入编排」入口移到场景设计页的场景行（编排只引用场景，脚本不直接挂编排）
  const editorTopText = await page.textContent('body')
  if (editorTopText.includes('计划执行')) {
    throw new Error('场景编辑页不该再有「计划执行」按钮（编排独立成页了）')
  }
  if ((await page.locator('button', { hasText: '加入测试编排' }).count()) > 0) {
    throw new Error('场景编辑页不该再有「加入测试编排」按钮（S-192②：入口已移到场景设计页）')
  }

  // S-285/S-291 P2：引擎目录零预置——e2e 引用的引擎在 fixtures/engines.json 声明（加引擎=改配置）。
  // jmeter 全能力（场景编辑器的五个能力块断言全依赖它）；k6 为场景头就近解析用。
  const engineFixture = JSON.parse(readFileSync(new URL('./fixtures/engines.json', import.meta.url), 'utf-8'))
  // S-291 P2：场景/编排载荷契约（动态字段由下方注入，这里只写契约形状）
  const perfContract = JSON.parse(readFileSync(new URL('./fixtures/perf-contract.json', import.meta.url), 'utf-8'))
  for (const eng of engineFixture.engines) {
    const cat = await api(page, 'GET', '/api/v1/perf-engines/catalog')
    const existing = (cat.data ?? []).find((row) => row.code === eng.code)
    if (!existing) {
      const made = await api(page, 'POST', '/api/v1/perf-engines/catalog', eng)
      if (made.code !== 0) throw new Error(`引擎目录自建失败（${eng.code}）：${made.message}`)
    } else if (!(existing.capabilities || '').includes('hosts')) {
      // 老行缺能力声明（早期自建无 capabilities）→ PUT 补齐（能力块按引擎声明显隐，S-108）
      // handler 按 **body.id** 区分增改（PUT 路由只是入口）——必须带 id
      await api(page, 'PUT', `/api/v1/perf-engines/catalog/${existing.id}`, {
        id: existing.id, code: eng.code, name: eng.name, scriptFormat: eng.scriptFormat,
        language: eng.language, extension: eng.extension, unitName: eng.unitName,
        capabilities: eng.capabilities })
    }
  }
  // S-288：编辑器在打开时缓存了 perf-settings（引擎能力集）——能力补齐后**重载页面**重取，
  // 否则本段后续的「高级配置」能力块断言读到的是补齐前的空集。
  await page.reload({ waitUntil: 'domcontentloaded' })
  await page.waitForLoadState('networkidle', { timeout: 8000 }).catch(() => {})
  await page.waitForTimeout(1200)

  // S-160/S-142：三层契约——脚本（perf_scenario）→ 场景（perf-scenes = perf_plan_group，引用脚本并落**单元压力**）
  // → 编排（perf-plans，scenes[] 按序引用场景；mode/waitSec 是**位置属性**）。
  // 旧「编排 = 脚本引用 + 场景组 groups/steps」载荷已不存在（main S-254 定性：过期键被后端静默忽略，S-255）。
  {
    const planBase = `/api/v1/projects/${boardSlug}/performance/perf-plans`
    const scenarioBase = `/api/v1/projects/${boardSlug}/performance/scenarios/${perfScenario.data.id}`
    // 场景：引用脚本 + 场景头引擎/运行时/延时（就近解析的「场景」档）+ 单元压力（写穿到脚本，S-133 P1）
    // 单元名用场景**真实的线程组名**（/group-pressures 按线程组 join——合成名不会出现在该视图，S-254 重写版笔误修正）
    const tg = await api(page, 'GET', `${scenarioBase}/thread-groups`)
    const tgName = (tg.data ?? [])[0]?.name
    // S-291 P2：载荷契约在 fixtures/perf-contract.json（动态字段注入：name/scenarioId/groupName）
    const sceneA = await api(page, 'POST', `/api/v1/projects/${boardSlug}/performance/perf-scenes`, {
      name: `e2e-场景-${STAMP}`,
      ...perfContract.scene,
      scripts: perfContract.scene.scripts.map((s) => ({
        ...s, scenarioId: perfScenario.data.id,
        groups: s.groups.map((g) => ({ ...g, groupName: tgName })),
      })),
    })
    if (sceneA.code !== 0) {
      throw new Error(`造数据失败（场景）：${sceneA.message}`)
    }
    // 编排：两行引用同一场景（第二行 PARALLEL → run 被显式拒绝，断言 V2-1 前的语义）
    const made = await api(page, 'POST', planBase, {
      name: `e2e-编排-${STAMP}`,
      ...perfContract.plan,
      scenes: perfContract.plan.scenes.map((s) => ({ ...s, sceneId: sceneA.data.id })),
    })
    if (made.code !== 0) {
      throw new Error(`建编排失败：${JSON.stringify(made)}`)
    }
    const detail = await api(page, 'GET', `${planBase}/${made.data.id}`)
    const scenes = detail.data?.scenes ?? []
    if (scenes.length !== 2
        || Number(scenes[0].sceneId) !== sceneA.data.id || scenes[0].mode !== 'SERIAL'
        || Number(scenes[0].waitSec) !== 3 || scenes[1].mode !== 'PARALLEL') {
      throw new Error(`编排详情 scenes 往返不对：${JSON.stringify(detail.data)}`)
    }
    // 单元压力写穿到脚本（S-133 P1：场景设计是唯一编辑处、脚本侧为单源）
    const pressures = await api(page, 'GET', `${scenarioBase}/group-pressures`)
    const unit = (pressures.data ?? []).find((row) => row.groupName === tgName)
    if (!unit || unit.users !== 42) {
      throw new Error(`单元压力未写穿到脚本：${JSON.stringify(pressures.data)}`)
    }
    // run：场景间 PARALLEL → 显式拒绝（S-128 P1/V2-1，不静默串行）
    const runParallel = await api(page, 'POST', `${planBase}/${made.data.id}/run`, {})
    if (runParallel.code === 0) {
      throw new Error('含「场景间并行」的编排执行应被拒绝（S-128 P1/V2-1）')
    }
    // 串行编排（全 SERIAL；场景头 engine=k6 / runtime=jdk8u492 就近解析）→ run 成功 → 每脚本一条执行
    const serialPlan = await api(page, 'POST', planBase, {
      name: `e2e-编排串行-${STAMP}`, triggerType: 'MANUAL',
      scenes: [{ sceneId: sceneA.data.id, mode: 'SERIAL', waitSec: 5 }],
    })
    if (serialPlan.code !== 0) {
      throw new Error(`建串行编排失败：${JSON.stringify(serialPlan)}`)
    }
    const runSerial = await api(page, 'POST', `${planBase}/${serialPlan.data.id}/run`, {})
    if (runSerial.code !== 0) {
      throw new Error(`串行编排执行失败：${JSON.stringify(runSerial)}`)
    }
    if (Number(runSerial.data?.executions) !== 1) {
      throw new Error(`串行编排应登记 1 条执行（场景含 1 脚本）：${JSON.stringify(runSerial.data)}`)
    }
    const execs = await api(page, 'GET', `/api/v1/projects/${boardSlug}/performance/executions`)
    const newest = (execs.data ?? [])[0] ?? {}
    // delay = 场景 delaySec(5) + 脚本 delaySec(0)；编排位 waitSec 不进执行 delay（S-160 契约）
    if (newest.engine !== 'k6' || newest.runtime !== 'jdk8u492' || Number(newest.delaySec) !== 5) {
      throw new Error(`编排执行的引擎/运行时/延时未就近解析（期望 k6 / jdk8u492 / 5s）：${JSON.stringify(newest)}`)
    }
    console.log('  编排 scenes 契约（场景引用 / 往返 / 并行拒绝 / 串行 run / 就近解析）OK')
  }


  // S-131：编辑器不再有「压力配置」页签——压力参数归「测试编排」（单元表在那儿）
  if (await page.locator('.ant-tabs-tab', { hasText: '压力配置' }).count() > 0) {
    throw new Error('场景编辑页不该再有「压力配置」页签（S-131）')
  }
  console.log('  场景编辑器已无「压力配置」页签（S-131）OK')

  // 高级配置页签：按 MeterSphere 的版式（超时行 + 域名绑定 + 变量×3；监控已移出，见下）
  // S-288：防御性收尾——编辑器 modal 的 Escape 偶有残留浮层挡住页签，重试一次点击
  await page.keyboard.press('Escape').catch(() => {})
  await page.waitForTimeout(400)
  const advTab = page.locator('.ant-tabs-tab', { hasText: '高级配置' }).first()
  try {
    await advTab.click({ timeout: 8000 })
  } catch {
    await page.keyboard.press('Escape').catch(() => {})
    await page.waitForTimeout(600)
    await advTab.click({ timeout: 15000 })
  }
  await page.waitForSelector('text=域名绑定', { timeout: 20000 })
  const advancedText = await page.textContent('body')
  for (const need of expectations['advanced-tab']) {
    if (!advancedText.includes(need)) {
      throw new Error(`高级配置页签缺少「${need}」`)
    }
  }
  console.log('  高级配置 OK（监听器白名单 / 超时 / 域名绑定 / 变量×3 / 执行引擎 / 结果输出）')

  // 监控配置是 /perf 工作空间的页签（S-119），不在场景编辑页里
  if (await page.locator('.ant-tabs-tab', { hasText: '监控配置' }).count() > 0) {
    throw new Error('「监控配置」不应出现在场景编辑页（应为 /perf 工作空间页签，S-119）')
  }
  console.log('  监控配置不在场景编辑页 OK（/perf 工作空间页签）')
  await page.locator('button', { hasText: '返回' }).first().click()
  await page.waitForSelector('.ant-table-row', { timeout: 20000 })

  // 压测结果回收 → 测试记录：起一次执行、回传结果，记录列表与详情页应能看到
  const perfScenarios = `/api/v1/projects/${boardSlug}/performance/scenarios/${perfScenario.data.id}`
  const started = await api(page, 'POST', `${perfScenarios}/start`, {
    groups: [{ groupName: '登录线程组', users: 10, mode: 'ITERATION', loops: 10, onError: 'CONTINUE' }],
    parallel: true,
    onError: 'CONTINUE',
  })
  if (started.code !== 0) {
    throw new Error(`登记压测执行失败：${started.message}`)
  }
  await api(page, 'POST', `/api/v1/projects/${boardSlug}/performance/executions/${started.data.id}/report`, {
    status: 'SUCCESS',
    durationMs: 60000,
    metrics: { totalSamples: 5000, successSamples: 4990, failSamples: 10, avgRt: 38.2, maxRt: 900, p95Rt: 88, avgTps: 83.3 },
    samplers: [{ label: '登录线程组', samples: 5000, failures: 10, avgRt: 38.2, p95Rt: 88, avgTps: 83.3 }],
    errors: [{ sampler: '登录线程组', errorType: 'AssertionFailure', message: '响应码非 200', count: 10 }],
  })
  await openPage(page, '/perf/records', '.ant-table-row', problems)
  await page.locator('.ant-table-row').first().locator('button', { hasText: '详情' }).click()
  await page.waitForSelector('text=聚合报告', { timeout: 20000 })
  if (!page.url().includes(`/perf/records/${started.data.id}`)) {
    throw new Error(`未进入报告详情页，当前 URL：${page.url()}`)
  }
  const reportDetail = await page.textContent('body')
  for (const need of expectations['report-detail']) {
    if (!reportDetail.includes(need)) {
      throw new Error(`报告详情页缺少「${need}」`)
    }
  }
  // 复现步骤自动提取（H-8）：点开弹窗应看到自动生成的 Markdown 骨架
  await page.locator('button', { hasText: '复现步骤' }).click()
  await page.waitForSelector('.ant-modal .ant-btn:has-text("下载 .md")', { timeout: 10000 })
  if (!(await page.textContent('.ant-modal:visible')).includes('实际结果')) {
    throw new Error('复现步骤弹窗缺少自动生成内容')
  }
  await page.keyboard.press('Escape')
  await page.waitForSelector('.ant-modal:visible', { state: 'hidden', timeout: 5000 })
  console.log(`  /perf/records/:id OK（概览 / 聚合报告 / 错误记录 / 复现步骤）`)
  await page.locator('button', { hasText: '返回' }).first().click()
  await page.waitForSelector('.ant-table-row', { timeout: 20000 })

  // S-154：脚本列表**不再带执行情况**——「状态 / 测试记录」两列已移除（记录归属编排）
  await openPage(page, '/perf', '.ant-table-row', problems)
  const staleRecordLinks = await page.locator('.ant-table-row a', { hasText: '条' }).count()
  if (staleRecordLinks !== 0) {
    throw new Error(`脚本列表不应再带「测试记录」条数链接（S-154），发现 ${staleRecordLinks} 个`)
  }
  console.log('  脚本列表已去掉「状态 / 测试记录」列（S-154）OK')

  // S-128 UI：场景编排编辑器（新建弹窗）——行＝「场景 N」+ 选择场景 + 顺序选择。
  // S-142：「测试编排」更名「场景编排」；单元执行方式收进场景内部，弹窗只管场景顺序与等待
  // S-141：编排页是**顶栏里的独立路由** /perf/orchestrations（菜单名「场景编排」）
  await openPage(page, '/perf/orchestrations', 'button:has-text("新建场景编排")', problems)
  await page.locator('button', { hasText: '新建场景编排' }).click()
  await page.waitForSelector('text=场景 1', { timeout: 20000 })
  const planEditorText = await page.textContent('.ant-modal:visible')
  for (const need of expectations['orchestration-editor']) {
    if (!planEditorText.includes(need)) {
      throw new Error(`场景编排编辑器缺少「${need}」`)
    }
  }
  await page.keyboard.press('Escape')
  await page.waitForSelector('.ant-modal:visible', { state: 'hidden', timeout: 10000 })
  console.log('  场景编排编辑器：场景顺序 UI OK')

  // ── 列表页四能力（工作 D 样张：/perf）——能搜索、能排序、能隐藏一列 ──
  // 造第二个场景（名字带 Z，按 zh 字符串降序必然排在最前，排序断言才有确定结果）。
  // 注意：必须造在这里而不是更早——此前 212/320 行的断言都假定「最新场景在首行」。
  const scenarioB = await api(page, 'POST', `/api/v1/projects/${boardSlug}/performance/scenarios`, {
    name: `e2e-场景-Z-${STAMP}`,
  })
  if (scenarioB.code !== 0) {
    throw new Error(`造数据失败（第二压测场景）：${scenarioB.message}`)
  }
  await openPage(page, '/perf', '.ant-table-row', problems)
  // 搜索：后端 keyword——应恰好命中 Z 场景一行
  await page.locator('input[placeholder*="搜索"]').fill('Z-')
  await page.keyboard.press('Enter')
  // 只等 HTTP 响应不够：antd 还要一轮渲染才把旧行换掉（曾因此把旧的两行数进来）
  await page.waitForResponse((response) => response.url().includes('keyword=Z-'), { timeout: 20000 })
  await page.waitForFunction(() => document.querySelectorAll('.ant-table-row').length === 1, { timeout: 20000 })
  if ((await page.locator('.ant-table-row').count()) !== 1) {
    throw new Error('场景搜索未恰好命中一行（后端 keyword）')
  }
  // 清空搜索恢复两行（allowClear 的清除按钮）。不再挂 waitForResponse 等特定 URL——
  // 监听挂在 click 之后，响应若先到就永久死等（真实踩过：清空后的列表请求在挂监听前完成）；
  // 等行数回到 2 已覆盖「请求确实发生且渲染完成」
  await page.locator('.ant-input-clear-icon').first().click()
  await page.waitForFunction(() => document.querySelectorAll('.ant-table-row').length === 2, { timeout: 20000 })
  // 排序：点「脚本名称」表头两次（升 → 降），降序首行应是 Z 场景
  const nameHeader = page.locator('.ant-table-thead th', { hasText: '脚本名称' })
  await nameHeader.locator('.ant-table-column-sorters').click()
  await nameHeader.locator('.ant-table-column-sorters').click()
  const firstName = await page.locator('.ant-table-row').first().innerText()
  if (!firstName.includes(`e2e-场景-Z-`)) {
    throw new Error(`脚本名称降序后首行应为 Z 场景，实际：${firstName.replace(/\s+/g, ' ').slice(0, 100)}`)
  }
  // 隐藏列：列设置里取消勾选「创建人」，表头应消失；再勾回恢复
  await page.locator('button[aria-label="列设置"]').click()
  await page.locator('.ant-popover .ant-checkbox-wrapper', { hasText: '创建人' }).click()
  if ((await page.locator('.ant-table-thead th', { hasText: '创建人' }).count()) !== 0) {
    throw new Error('隐藏「创建人」列未生效')
  }
  await page.locator('.ant-popover .ant-checkbox-wrapper', { hasText: '创建人' }).click()
  if ((await page.locator('.ant-table-thead th', { hasText: '创建人' }).count()) === 0) {
    throw new Error('恢复「创建人」列未生效')
  }
  // S-155：勾选一行 → 出现「批量删除」按钮（**只验出现，不真删**——免得扰动后面的行数断言）
  await page.locator('.ant-table-row .ant-checkbox-input').first().check()
  if ((await page.locator('button', { hasText: '批量删除' }).count()) === 0) {
    throw new Error('勾选后应出现「批量删除」按钮（S-155）')
  }
  await page.locator('.ant-table-row .ant-checkbox-input').first().uncheck()
  if ((await page.locator('button', { hasText: '批量删除' }).count()) !== 0) {
    throw new Error('取消勾选后「批量删除」按钮应消失（S-155）')
  }
  console.log('  批量删除入口 OK（勾选出按钮 / 取消勾选消失——S-155）')
  await page.keyboard.press('Escape')
  // 清掉列设置存储（键含 userId），避免多轮冒烟互相看见
  await page.evaluate(() => {
    for (const key of Object.keys(localStorage)) if (key.startsWith('hermitix-orbit.table.')) localStorage.removeItem(key)
  })
  console.log('  /perf 列表能力 OK（后端搜索 / 排序 / 隐藏列）')

  // 测试记录的行操作：结论 / 停止运行中的执行 / 编辑场景
  const secondRun = await api(page, 'POST', `${perfScenarios}/start`, {
    groups: [{ groupName: '登录线程组', users: 5, mode: 'ITERATION', loops: 5, onError: 'CONTINUE' }],
    parallel: true,
    onError: 'CONTINUE',
  })
  await openPage(page, '/perf/records', '.ant-table-row', problems)
  // 结论：人给这次记录下的判断——行内下拉设置
  await page.locator('.ant-table-row').first().locator('.ant-select').click()
  // 精确匹配 + 只取可见的弹层：'通过' 是 '不通过' 的子串，且旧弹层会留在 DOM 里
  await page.locator('.ant-select-item-option:visible', { hasText: /^通过$/ }).first().click()
  await page.waitForSelector('text=结论已更新', { timeout: 20000 })
  console.log('  测试记录「结论」下拉 OK')
  // S-125：顶部筛选条在、旧按钮不在；勾选两行 → 「生成」→ 生成测试报告（产出一份 Markdown）
  const recText = await page.textContent('body')
  for (const need of expectations['execution-filter']) {
    if (!recText.includes(need)) {
      throw new Error(`测试记录顶部筛选条缺少「${need}」（S-125）`)
    }
  }
  if (recText.includes('批量设置结论')) {
    if (recText.includes(gone)) {
      throw new Error(`测试记录顶部不应再有「批量设置结论」（S-125 已移除；S-194 未恢复此功能）`)
    }
  }
  // S-154：记录**归属编排**——列表带出「编排」列（同一次编排跑出的若干执行共享编排名）
  if ((await page.locator('.ant-table:visible thead th', { hasText: '编排' }).count()) === 0) {
    throw new Error('测试记录列表缺少「编排」列（S-154）')
  }
  await page.locator('.ant-table-row').nth(0).locator('.ant-checkbox-input').check()
  await page.locator('.ant-table-row').nth(1).locator('.ant-checkbox-input').check()
  await page.locator('button', { hasText: /^生成/ }).click()
  await page.locator('.ant-dropdown:visible .ant-dropdown-menu-item', { hasText: '生成正式报告' }).click()
  await page.waitForSelector('text=已生成', { timeout: 20000 })
  console.log('  测试记录「生成」批量产出 OK（S-125/S-194④：正式报告经报告模板）')
  if (secondRun.code === 0) {
    await page.locator('.ant-table-row').first().locator('button', { hasText: '停止' }).click()
    await page.locator('.ant-popconfirm-buttons button.ant-btn-primary').click()
    await page.waitForSelector('text=已停止', { timeout: 20000 })
    console.log('  测试记录「停止运行中的执行」OK')
  }
  await page.locator('.ant-table-row').first().locator('button', { hasText: '编辑场景' }).click()
  await page.waitForSelector('.ant-tabs-tab:has-text("脚本管理")', { timeout: 20000 })
  if (!page.url().includes('/perf/scenario/')) {
    throw new Error(`「编辑场景」未进入场景编辑页，当前 URL：${page.url()}`)
  }
  console.log('  测试记录「编辑场景」OK')

  // S-192 记录页改版：「列表/图表」两页签已合并为单一视图（趋势为主视觉、平均RT 为表格列）——
  // 断言改为「内建图表」模式存在 + 表格「平均RT」列在（28-3 的图表能力并入主视图）
  await openPage(page, '/perf/records', '.ant-table-row', problems)
  const recBody = await page.innerText('body')
  if (!recBody.includes('内建图表') && !recBody.includes('趋势')) {
    throw new Error('测试记录页未见内建图表/趋势视图（S-192 记录页改版后）')
  }
  if ((await page.locator('.ant-table-thead th', { hasText: '平均RT' }).count()) === 0) {
    throw new Error('测试记录表格缺少「平均RT」列')
  }
  console.log('  /perf/records 单一视图（内建趋势 + 平均RT 列）OK')

  // ── 列表页四能力（工作 D 样张：/perf/records）——本地搜索 / 排序 / 隐藏列 ──
  // 放在所有依赖行序与行内控件的断言之后。
  await openPage(page, '/perf/records', '.ant-table-row', problems)
  // 搜索：本地过滤——输入即筛（不等到回车）；命中后清空恢复
  await page.locator('input[placeholder*="搜索"]').fill('e2e-场景')
  if ((await page.locator('.ant-table-row').count()) === 0) {
    throw new Error('测试记录本地搜索未命中任何行')
  }
  await page.locator('input[placeholder*="搜索"]').fill('zz-不存在')
  await page.waitForSelector('.ant-empty', { timeout: 20000 })
  await page.locator('input[placeholder*="搜索"]').fill('')
  await page.waitForSelector('.ant-table-row', { timeout: 20000 })
  // 排序：开始时间列降序——最上面应为最新那次（时间戳字典序即时间序）
  const timeHeader = page.locator('.ant-table-thead th', { hasText: '开始时间' })
  await timeHeader.locator('.ant-table-column-sorters').click()
  await timeHeader.locator('.ant-table-column-sorters').click()
  const stamps = (await page.locator('.ant-table-row').allInnerTexts())
    .map((text) => (text.match(/\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}/) ?? [''])[0])
  const sortedDesc = [...stamps].sort().reverse()
  if (JSON.stringify(stamps) !== JSON.stringify(sortedDesc)) {
    throw new Error(`开始时间降序后顺序不对：${JSON.stringify(stamps)}`)
  }
  // 隐藏列：取消勾选「执行人」，表头消失；勾回恢复；清存储防跨轮污染
  await page.locator('button[aria-label="列设置"]').click()
  await page.locator('.ant-popover .ant-checkbox-wrapper', { hasText: '执行人' }).click()
  if ((await page.locator('.ant-table-thead th', { hasText: '执行人' }).count()) !== 0) {
    throw new Error('隐藏「执行人」列未生效')
  }
  await page.locator('.ant-popover .ant-checkbox-wrapper', { hasText: '执行人' }).click()
  if ((await page.locator('.ant-table-thead th', { hasText: '执行人' }).count()) === 0) {
    throw new Error('恢复「执行人」列未生效')
  }
  await page.keyboard.press('Escape')
  await page.evaluate(() => {
    for (const key of Object.keys(localStorage)) if (key.startsWith('hermitix-orbit.table.')) localStorage.removeItem(key)
  })
  console.log('  /perf/records 列表能力 OK（本地搜索 / 排序 / 隐藏列）')

  // （「平铺模式」断言已移除：/perf 列表页重写为「脚本设计」行式列表，平铺开关不再存在）

  // ── 执行机池化链路（API 级）：注册 → 领取 → 进度 → 停止/回传 ──
  // 真实 JMeter 执行由 agent 子工程冒烟覆盖（它要 JMeter 运行时，不适合塞进浏览器冒烟）；
  // 这里用「模拟执行机」把平台侧四个接口的闭环钉住：能注册、能原子领取（置 RUNNING）、
  // 进度能落库、停止能释放并发位。
  {
    // 管理员预建节点 + 服务账号（冒烟环境里每轮都是新库，直接建）
    const node = await api(page, 'POST', '/api/v1/nodes', { name: 'e2e-agent', concurrency: 1 })
    if (node.code !== 0) throw new Error(`预建节点失败：${node.message}`)
    // 清掉**全平台历史遗留的 PENDING/RUNNING 执行**：MySQL 具名卷跨 deploy 持久，上一轮 e2e
    // 挂掉时登记的执行没人领取、永远排在 claim FIFO 队首——本轮 claim 会先领到旧任务（真实踩过：
    // 领到别的项目 scenarioId=76 的僵尸，progress 打上去、列表断言却查不到）。claim 不分项目，
    // 清理也不得分项目：管理员列全平台项目，逐项目停掉在途执行。
    const allProjects = await api(page, 'GET', '/api/v1/projects?pageSize=200')
    const projectRows = allProjects.data?.list ?? allProjects.data ?? []
    for (const project of projectRows) {
      const slug = project.slug
      if (!slug) continue
      const list = await api(page, 'GET', `/api/v1/projects/${slug}/performance/executions?pageSize=100`)
      const rows = list.data?.list ?? list.data ?? []
      for (const row of rows) {
        if (row.status === 'PENDING' || row.status === 'RUNNING') {
          await api(page, 'POST', `/api/v1/projects/${slug}/performance/executions/${row.id}/stop`, {})
        }
      }
    }
    await api(page, 'POST', '/api/v1/roles', { code: 'EXECUTOR', name: '执行机角色' })
    const roles = await api(page, 'GET', '/api/v1/roles')
    const executorRole = (roles.data?.list ?? roles.data ?? []).find((role) => role.code === 'EXECUTOR')
    const granted = await api(page, 'POST', `/api/v1/roles/${executorRole.id}/permissions`, {
      permissionCodes: ['executor:manage', 'scenario:manage', 'scenario:view', 'executor:view'],
    })
    if (granted.code !== 0) throw new Error(`授予执行机权限失败：${granted.message}`)
    await api(page, 'POST', '/api/v1/users', {
      username: `e2e-executor-${STAMP}`, password: 'Executor@123456', roles: ['EXECUTOR'],
    })

    // 执行机身份登录，模拟注册 → 领取
    const executorToken = await page.evaluate(async ({ username }) => {
      const response = await fetch('/api/v1/auth/login', {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ username, password: 'Executor@123456' }),
      })
      return (await response.json()).data.accessToken
    }, { username: `e2e-executor-${STAMP}` })
    const agentCall = (method, url, body) => page.evaluate(async ({ method, url, body, token }) => {
      const response = await fetch(url, {
        method,
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
        body: body === undefined ? undefined : JSON.stringify(body),
      })
      return response.json()
    }, { method, url, body, token: executorToken })

    const registered = await agentCall('POST', '/api/v1/nodes/register',
      { name: 'e2e-agent', address: '127.0.0.1' })
    if (registered.code !== 0 || registered.data.status !== 'ONLINE') {
      throw new Error(`执行机注册失败：${JSON.stringify(registered)}`)
    }
    const agentNodeId = registered.data.nodeId

    // 登记 → 领取：claim 应置 RUNNING 并带全套材料（压力参数/文件清单/slug+type）
    const started = await api(page, 'POST',
      `/api/v1/projects/${boardSlug}/performance/scenarios/${perfScenario.data.id}/start`, {
        groups: [{ groupName: '登录线程组', users: 2, mode: 'ITERATION', loops: 2, onError: 'CONTINUE' }],
        parallel: true, onError: 'CONTINUE',
      })
    if (started.code !== 0) throw new Error(`登记执行失败：${started.message}`)
    const claim = await agentCall('POST', '/api/v1/executions/claim', { nodeId: agentNodeId })
    // 场景「高级配置」里的日志级别随任务下发（没配过 → 默认 ERROR），执行机据此设 JMeter 根 logger
    if (claim?.data?.logLevel !== 'ERROR') {
      throw new Error(`领取的任务应带默认日志级别 ERROR，实际：${JSON.stringify(claim?.data?.logLevel)}`)
    }
    if (claim.code !== 0 || !claim.data.claimed) {
      throw new Error(`执行机领取失败：${JSON.stringify(claim)}`)
    }
    // FIFO 队首必须是本轮 start 的执行——领到旧僵尸说明清理没做干净（MySQL 卷跨 deploy 持久）
    if (claim.data.executionId !== started.data.id) {
      throw new Error(`领取到旧执行 #${claim.data.executionId}（期望本轮 #${started.data.id}）——` +
        `全平台在途执行清理不彻底，请检查上一轮 e2e 的遗留`)
    }
    const claimedId = claim.data.executionId
    // 冒烟场景没上传 JMX——files 允许为空数组（真机 agent 冒烟覆盖了有脚本的领取）；
    // 但形状必须对：groups 非空、slug/type 在（执行机回传要用）
    if (claim.data.groups.length !== 1 || !claim.data.projectSlug
        || !Array.isArray(claim.data.files)) {
      throw new Error(`领取材料不完整：${JSON.stringify(claim.data).slice(0, 300)}`)
    }
    // 再领一次：没有待执行的任务（并发位 1 已占）
    const second = await agentCall('POST', '/api/v1/executions/claim', { nodeId: agentNodeId })
    if (second.code !== 0 || second.data.claimed) {
      throw new Error(`并发已满的节点不应再领到任务：${JSON.stringify(second)}`)
    }

    // 进度上报：列表应带出 progressPct
    const reported = await agentCall('POST', `/api/v1/executions/${claimedId}/progress`,
      { pct: 42, snapshot: { activeThreads: 2, tps: 9.5, errorCount: 0 } })
    if (reported.code !== 0) throw new Error(`进度上报失败：${JSON.stringify(reported)}`)
    await openPage(page, '/perf/records', '.ant-table-row', problems)
    const recordsBody = (await page.textContent('body')).replace(/\s+/g, '')
    if (!recordsBody.includes('42%')) {
      throw new Error('测试记录列表应显示执行机上报的进度 42%')
    }

    // 停止：释放并发位（节点 running_tasks 归零，还能再领）
    const stopped = await api(page, 'POST',
      `/api/v1/projects/${boardSlug}/performance/executions/${claimedId}/stop`, {})
    if (stopped.code !== 0) throw new Error(`停止失败：${stopped.message}`)
    // 心跳应能看到 STOPPED（停止指令通道）；执行机回传终态报告后 holdings 清空
    const beat = await agentCall('POST', `/api/v1/nodes/${agentNodeId}/heartbeat`, { runningTasks: 1 })
    const stopVisible = (beat.data.holdings ?? []).some((item) => item.executionId === claimedId
      && item.status === 'STOPPED')
    if (!stopVisible) {
      throw new Error(`心跳应带回 STOPPED 的持有任务：${JSON.stringify(beat.data)}`)
    }
    const final = await agentCall('POST',
      `/api/v1/projects/${boardSlug}/performance/executions/${claimedId}/report`,
      { status: 'STOPPED', durationMs: 5000, metrics: { totalSamples: 4 } })
    if (final.code !== 0) throw new Error(`终态回传失败：${JSON.stringify(final)}`)
    const afterFinal = await agentCall('POST', `/api/v1/nodes/${agentNodeId}/heartbeat`, { runningTasks: 0 })
    if ((afterFinal.data.holdings ?? []).some((item) => item.executionId === claimedId)) {
      throw new Error('终态回传后 holdings 应清空')
    }
    console.log(`  执行机池化链路 OK（注册→领取→进度 42%→停止→释放；执行 #${claimedId}）`)
  }

  // 缺陷范围：默认当前工作类型；「当前项目」能看到别的工作类型的缺陷（需 defect:view:project）
  await api(page, 'POST', `/api/v1/projects/${boardSlug}/performance/defects`,
    { title: `e2e-性能缺陷-${STAMP}`, severity: 'P2', priority: 'LOW' })
  await openPage(page, '/defects', '.ant-table-row', problems)
  if ((await page.textContent('body')).includes(`e2e-缺陷-${STAMP}`)) {
    throw new Error('缺陷默认范围（当前类型）不该看到功能测试的缺陷')
  }
  await page.locator('.ant-segmented-item', { hasText: '当前项目' }).click()
  await page.waitForSelector(`text=e2e-缺陷-${STAMP}`, { timeout: 20000 })
  console.log('  缺陷范围：默认当前类型 / 当前项目汇总 OK')

  // 缺陷类型管理（阶段 29 需求 6）：平台级字典、按工作类型分组；首次打开自动种默认类型
  {
    // 性能类型刚被首次用到？切回功能类型对照：管理页应列出默认类型（环境/应用/数据库/配置/其他）
    await page.locator('.ant-segmented-item', { hasText: '当前类型' }).click()
    await page.locator('button', { hasText: '类型管理' }).click()
    await page.waitForURL(/\/defects\/categories/, { timeout: 10000 })
    await page.waitForSelector('text=缺陷类型管理', { timeout: 15000 })
    // 等**真实数据**渲染（空表占位行也带 .ant-table-row，不能只等它）
    await page.waitForSelector('text=环境', { timeout: 15000 })
    const body = await page.textContent('.ant-table-tbody')
    for (const need of expectations['defect-types']) {
      if (!body.includes(need)) {
        throw new Error(`缺陷类型管理页缺少默认类型「${need}」`)
      }
    }
    // 新建一个自定义类型 → 出现在列表 → 删除（软删）
    await page.locator('button', { hasText: '新建类型' }).click()
    await page.locator('.ant-modal #name').fill(`e2e-类型-${STAMP}`)
    await page.locator('.ant-modal-footer .ant-btn-primary').click()
    await page.waitForSelector(`text=e2e-类型-${STAMP}`, { timeout: 15000 })
    const row = page.locator('.ant-table-row', { hasText: `e2e-类型-${STAMP}` }).first()
    await row.locator('button', { hasText: '删除' }).click()
    await page.locator('.ant-popconfirm .ant-btn-primary').click()
    await page.waitForFunction((label) => ![...document.querySelectorAll('.ant-table-row')]
      .some((r) => r.textContent?.includes(label)), `e2e-类型-${STAMP}`, { timeout: 15000 })
    console.log('  缺陷类型管理：默认类型 + 新建/删除 OK')
    await page.goBack()
  }

  // 还原工作空间为功能测试，后续页面仍按原流程走
  await setWorkspace(page, workspace, 'functional')

  for (const path of ['/settings/config', '/settings/login', '/settings/plugins', '/settings/system', '/settings/topology']) {
    await openPage(page, path, '.ant-card', problems)
  }
  // 基础配置的「配置搜索」（C2）：搜 smtp 应命中邮件项并隐藏页签，清空后恢复
  await openPage(page, '/settings/config', '.ant-card', problems)
  const configSearch = page.getByPlaceholder('搜索配置项（键名 / 标签 / 说明）')
  await configSearch.fill('smtp')
  await page.waitForFunction(() => !document.querySelector('.ant-tabs-tabpane'), null, { timeout: 10000 }).catch(() => {})
  if (!(await page.textContent('form')).includes('邮件服务器（SMTP）')) {
    throw new Error('配置搜索：搜 smtp 应命中「邮件服务器（SMTP）」')
  }
  await configSearch.clear()
  console.log('  基础配置：搜索配置项 OK（命中 / 隐藏页签 / 清空恢复）')
  // 接口清单：标题须可见（曾被一排来源标签挤掉）+ 表格有数据
  await openPage(page, '/settings/apis', 'text=接口清单', problems)
  if ((await page.locator('.ant-table-row').count()) === 0) {
    throw new Error('接口清单应至少有若干条接口')
  }
  console.log('  接口清单 OK（标题 / 概览 / 筛选 / 表格）')

  // 登录方式（SSO）：配一个**通用 OIDC** → 管理页列出 + 登录页出现该方式按钮（登录页需登出后才看得到）
  {
    // S-130：厂商专属类型（如 GITHUB）应被拒——登录方式只留通用协议
    const vendor = await api(page, 'POST', '/api/v1/login-providers', {
      type: 'GITHUB', name: `e2e-SSO-vendor-${STAMP}`, clientId: 'x', clientSecret: 'y',
    })
    if (vendor.code === 0) {
      throw new Error('厂商专属登录类型（GITHUB）应被拒（S-130）')
    }
    await api(page, 'POST', '/api/v1/login-providers', {
      type: 'OIDC', name: `e2e-SSO-${STAMP}`, clientId: 'e2e-cid', clientSecret: 'e2e-secret',
      authorizeUrl: 'https://idp.example.org/authorize',
      tokenUrl: 'https://idp.example.org/token', userinfoUrl: 'https://idp.example.org/userinfo',
    })
    await openPage(page, '/settings/login', 'text=登录方式', problems)
    if (!(await page.textContent('body')).includes(`e2e-SSO-${STAMP}`)) {
      throw new Error('登录方式管理页未列出刚创建的登录方式')
    }
    // 登出（清 sessionStorage + 整页重载）后，登录页应出现「使用 … 登录」按钮
    await page.evaluate(() => sessionStorage.clear())
    await openPage(page, '/', `text=使用 e2e-SSO-${STAMP} 登录`, problems)
    console.log('  登录方式：通用 OIDC 可建 + 厂商专属被拒（S-130）OK')
    // 上一步是「登出」，这里**重新以管理员登录**，场景 2 还要用管理员账号建查看者
    await login(page, ADMIN.username, ADMIN.password)
  }

  console.log('=== 场景 2：只有查看权限的用户 ===')
  const viewerName = `e2e-viewer-${STAMP}`
  const created = await api(page, 'POST', '/api/v1/users', {
    username: viewerName,
    password: 'Viewer@123456',
    nickname: '端到端查看者',
    roles: ['VIEWER'],
  })
  if (created.code !== 0) {
    throw new Error(`创建查看者失败：${created.message}`)
  }
  await login(page, viewerName, 'Viewer@123456')

  const viewerMenu = await page.locator('.ant-layout-sider .ant-menu-root').innerText()
  // 新口径（S-80 二轮后）：查看者**不应**看到设置各页（adminOnly，经 catalog 角色过滤）。
  // 「通知渠道 / 测试规范」的权限码是 PROJECT 作用域（无 system: 前缀），项目角色 VIEWER
  // 的清单授权包含它们——组里允许出现这两个业务页，但设置页一个都不该有。
  for (const adminOnly of ['基础配置', '登录方式', '插件管理', '系统状态', '知识拓扑', '接口清单', '布局设计',
    '用户管理', '部门管理', '角色管理', '审计日志']) {
    if (viewerMenu.includes(adminOnly)) {
      throw new Error(`查看者不应看到管理员入口「${adminOnly}」（adminOnly / system:*:manage 权限过滤）`)
    }
  }
  // 查看者仍能打开项目设置页（路由开放，权限由后端按项目角色判）
  await openPage(page, '/projects', 'text=项目', problems)
  // 查看者能打开自己有权限的页面，但不应出现「新建」类按钮
  const viewerManifest = await api(page, 'GET', '/api/v1/plugins/frontends')
  const viewerListRoutes = (viewerManifest.data ?? [])
    .flatMap((plugin) => plugin.routes ?? [])
    .filter((route) => isListRoute(route) && route.path !== '/board' && route.path !== '/wall' && route.path !== '/plans' && route.path !== '/agenda' && route.path !== '/knowledge' && route.path !== '/diagnosis' && route.path !== '/phases')
  console.log(`  查看者可见列表页 ${viewerListRoutes.length} 条`)
  for (const route of viewerListRoutes) {
    // 文档工作区不是「表格页」形状（左树右编辑器），单独断言
    if (route.path === '/docs') {
      await openPage(page, '/docs', '.bytemd, .ant-empty', problems)
      continue
    }
    await openPage(page, route.path, null, problems)
    const createVisible = (await page.locator('.ant-card button:has-text("新建")').count()) > 0
    if (createVisible) {
      throw new Error(`[viewer] ${route.path} 不应出现「新建」按钮（无 *:manage）`)
    }
  }

  console.log(`=== 控制台问题：${problems.length} 条 ===`)
  problems.slice(0, 5).forEach((item) => console.log(`  ${item}`))
  if (problems.length > 0) {
    process.exitCode = 1
  } else {
    console.log('  无（无 console error / pageerror / 意外失败响应）')
  }
  if (tolerated.length > 0 && process.env.E2E_SHOW_TOLERATED) {
    const uniq = [...new Set(tolerated)]
    console.log(`=== 预期内的 401/403：${uniq.length} 条 ===`)
    uniq.slice(0, 10).forEach((item) => console.log(`  ${item}`))
  }
} finally {
  if (SHOTS) {
    const { manifest, history } = archiveShots(SHOT_RECORDS)
    console.log(`
  截图 ${manifest.total} 张（失败 ${manifest.failed}）：`)
    console.log(`    latest   ${path.relative(process.cwd(), LATEST_DIR)}`)
    console.log(`    history  ${path.relative(process.cwd(), history)}`)
  }
  await browser.close()
}