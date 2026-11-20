const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token }
const projects = await (await fetch(base + '/api/v1/projects', { headers: h })).json()
const proj = (projects.data?.list ?? projects.data ?? [])[0]
const scope = (p) => base + '/api/v1/projects/' + proj.slug + '/performance' + p
// 1) 建场景（perf_plan_group：engine=jmeter + pool 引用）——先看 pools 列表拿 id
const pools = await (await fetch(base + '/api/v1/ops/pools?domain=PERF', { headers: h })).json()
console.log('[POOLS]', JSON.stringify(pools).slice(0, 250))
const poolId = (pools.data ?? [])[0]?.id
const scene = await (await fetch(scope('/perf-scenes'), { method: 'POST', headers: h, body: JSON.stringify({ name: 'W3 小压场景', engine: 'jmeter', poolId, scenarioId: 34 }) })).json()
console.log('[SCENE]', JSON.stringify(scene).slice(0, 250))
const sceneId = scene.data?.id
// 2) 编排挂场景（group）
const put = await fetch(scope('/perf-plans/1'), { method: 'PUT', headers: h, body: JSON.stringify({ name: 'W3 小压编排', scenes: [{ sceneId, mode: 'SERIAL', waitSec: 0 }] }) })
console.log('[SCENES]', put.status, JSON.stringify(await put.json()).slice(0, 150))
// 3) run
const run = await (await fetch(scope('/perf-plans/1/run'), { method: 'POST', headers: h, body: JSON.stringify({ triggerType: 'MANUAL' }) })).json()
console.log('[RUN]', JSON.stringify(run).slice(0, 500))