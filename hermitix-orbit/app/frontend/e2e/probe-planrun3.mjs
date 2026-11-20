const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token }
// 池列表（全局）
const pools = await (await fetch(base + '/api/v1/ops/pools', { headers: h })).json()
const pool = (pools.data ?? []).find(x => x.name === 'w3pool') ?? null
const projects = await (await fetch(base + '/api/v1/projects', { headers: h })).json()
const proj = (projects.data?.list ?? projects.data ?? [])[0]
const scope = (p) => base + '/api/v1/projects/' + proj.slug + '/performance' + p
console.log('[POOL]', JSON.stringify(pools.data ?? pools).slice(0, 250))
// 场景 1 挂脚本（scenario 34 + 线程组）
const detail = await (await fetch(scope('/perf-scenes/1'), { headers: h })).json()
const d = detail.data ?? detail
console.log('[DETAIL]', JSON.stringify(d).slice(0, 300))
const body = {
  name: d.name, description: d.description,
  scripts: [{
    scenarioId: 34, engine: 'jmeter', poolId: pool?.id, delaySec: 0, parallel: false, waitSec: 0,
    groups: [{ groupName: '登录压测组', users: 1, mode: 'DURATION', loops: -1, durationSec: 30, rampUpSec: 0, delaySec: 0, onError: 'CONTINUE', waitSec: 0 }],
  }],
}
const put = await fetch(scope('/perf-scenes/1'), { method: 'PUT', headers: h, body: JSON.stringify(body) })
console.log('[SCENE-PUT]', put.status, JSON.stringify(await put.json()).slice(0, 200))
// run
const run = await (await fetch(base + '/api/v1/projects/' + proj.slug + '/performance/perf-plans/1/run', { method: 'POST', headers: h, body: JSON.stringify({ triggerType: 'MANUAL' }) })).json()
console.log('[RUN]', JSON.stringify(run).slice(0, 400))