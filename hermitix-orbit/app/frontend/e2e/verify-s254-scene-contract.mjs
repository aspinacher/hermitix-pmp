/** 一次性验证(S-254 重写段):脚本→场景→编排三层契约对容器真跑(纯 API,不受 S-258 页面占位影响)。 */
import { chromium } from 'playwright'
const SHELL = process.env.SHELL_URL ?? 'http://localhost:8080'
const STAMP = Date.now()
const browser = await chromium.launch({ channel: 'chromium' })
let fail = 0
const ok = (label, cond, detail) => { if (cond) { console.log('  OK ' + label) } else { fail++; console.log('  FAIL ' + label + ' :: ' + (detail ?? '')) } }
try {
  const page = await browser.newPage()
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.evaluate(() => sessionStorage.clear())
  await page.goto(SHELL + '/', { waitUntil: 'domcontentloaded' })
  await page.fill('input[autocomplete="username"]', 'admin')
  await page.fill('input[type="password"]', 'Admin@123456')
  await page.click('button[type="submit"]')
  await page.waitForSelector('text=欢迎', { timeout: 30000 })
  const api = (method, url, body) => page.evaluate(async ({ method, url, body }) => {
    const token = sessionStorage.getItem('hermitix-orbit.token')
    const res = await fetch(url, { method, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) }, body: body === undefined ? undefined : JSON.stringify(body) })
    return res.json()
  }, { method, url, body })
  const systemCode = 'v254-sys-' + STAMP
  await api('POST', '/api/v1/systems', { name: 'v254-系统-' + STAMP, code: systemCode })
  const slug = 'v254-board-' + STAMP
  const project = await api('POST', '/api/v1/projects', { name: 'v254-项目-' + STAMP, slug, systemCode, visibility: 'PUBLIC' })
  const P = '/api/v1/projects/' + slug + '/performance'
  // ① 脚本(perf_scenario)
  const script = await api('POST', P + '/scenarios', { name: 'v254-脚本-' + STAMP })
  ok('建脚本(旧 scenarios 接口仍可用)', script.code === 0 && script.data?.id > 0, JSON.stringify(script))
  const scriptId = script.data.id
  // ①b 测试单元(perf_thread_group,S-217C 手工定义;写穿压力的宿主行)
  const unitUpsert = await api('POST', P + '/scenarios/' + scriptId + '/thread-groups',
    { name: '登录线程组', numThreads: 42, mode: 'ITERATION', loops: 5 })
  ok('建测试单元(thread-groups)', unitUpsert.code === 0, JSON.stringify(unitUpsert))
  // ② 场景(perf-scenes,引用脚本 + 场景头引擎/延时 + 单元压力)
  const scene = await api('POST', P + '/perf-scenes', {
    name: 'v254-场景-' + STAMP, engine: 'k6', runtime: 'jdk8u492', delaySec: 5,
    scripts: [{ scenarioId: scriptId, parallel: false, waitSec: 0,
      groups: [{ groupName: '登录线程组', users: 42, mode: 'ITERATION', loops: 5, onError: 'CONTINUE' }] }] })
  ok('建场景(perf-scenes,含脚本行+单元)', scene.code === 0 && scene.data?.id > 0, JSON.stringify(scene))
  const sceneId = scene.data.id
  // ③ 单元压力写穿到脚本(group-pressures)
  const pressures = await api('GET', P + '/scenarios/' + scriptId + '/group-pressures')
  const unit = (pressures.data ?? []).find((row) => row.groupName === '登录线程组')
  ok('单元压力写穿(users=42)', !!unit && unit.users === 42, JSON.stringify(pressures.data))
  // ④ 编排(scenes[] 位置属性)
  const made = await api('POST', P + '/perf-plans', { name: 'v254-编排-' + STAMP, triggerType: 'MANUAL',
    scenes: [{ sceneId, mode: 'SERIAL', waitSec: 3 }, { sceneId, mode: 'PARALLEL' }] })
  ok('建编排(scenes 载荷)', made.code === 0 && made.data?.id > 0, JSON.stringify(made))
  const detail = await api('GET', P + '/perf-plans/' + made.data.id)
  const scenes = detail.data?.scenes ?? []
  ok('编排详情 scenes 往返(2 行/SERIAL+3/PARALLEL)',
    scenes.length === 2 && Number(scenes[0].sceneId) === sceneId && scenes[0].mode === 'SERIAL' && Number(scenes[0].waitSec) === 3 && scenes[1].mode === 'PARALLEL',
    JSON.stringify(detail.data).slice(0, 300))
  // ⑤ run:场景间 PARALLEL → 显式拒绝
  const runPar = await api('POST', P + '/perf-plans/' + made.data.id + '/run', {})
  ok('并行 run 被拒绝(1001)', runPar.code === 1001, JSON.stringify(runPar))
  // ⑥ 串行 run → 每脚本一条执行;场景头引擎就近
  const serial = await api('POST', P + '/perf-plans', { name: 'v254-编排串行-' + STAMP, triggerType: 'MANUAL',
    scenes: [{ sceneId, mode: 'SERIAL', waitSec: 5 }] })
  const runSer = await api('POST', P + '/perf-plans/' + serial.data.id + '/run', {})
  ok('串行 run 成功且 executions=1', runSer.code === 0 && Number(runSer.data?.executions) === 1, JSON.stringify(runSer))
  const execs = await api('GET', P + '/executions')
  const newest = (execs.data ?? [])[0] ?? {}
  ok('执行就近解析(k6/jdk8u492/delay=5)', newest.engine === 'k6' && newest.runtime === 'jdk8u492' && Number(newest.delaySec) === 5, JSON.stringify(newest).slice(0, 260))
} finally { await browser.close() }
console.log(fail === 0 ? '=== 全部通过 ===' : '=== 失败 ' + fail + ' 项 ===')
if (fail > 0) process.exitCode = 1