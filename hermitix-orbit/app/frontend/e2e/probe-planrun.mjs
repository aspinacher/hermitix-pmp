const base = 'http://localhost:8080'
import { readFileSync } from 'node:fs'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const loginBody = await loginRes.json()
const token = loginBody.data?.accessToken
const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token }
// 项目上下文（pay/performance）
const projects = await (await fetch(base + '/api/v1/projects', { headers: h })).json()
const proj = (projects.data?.list ?? projects.data ?? [])[0]
const scope = (p) => base + '/api/v1/projects/' + proj.slug + '/performance' + p
// 1) 建编排（空，MANUAL）
const plan = await (await fetch(scope('/perf-plans'), { method: 'POST', headers: h, body: JSON.stringify({ name: 'W3 小压编排', description: 'S-98b W4 真实小压' }) })).json()
console.log('[PLAN]', JSON.stringify(plan).slice(0, 150))
const planId = plan.data?.id
// 2) 挂场景 34（串行）
const put = await fetch(scope('/perf-plans/' + planId), { method: 'PUT', headers: h, body: JSON.stringify({ name: 'W3 小压编排', scenes: [{ sceneId: 34, mode: 'SERIAL', waitSec: 0 }] }) })
console.log('[SCENES]', put.status, JSON.stringify(await put.json()).slice(0, 150))
// 3) run
const run = await (await fetch(scope('/perf-plans/' + planId + '/run'), { method: 'POST', headers: h, body: JSON.stringify({ triggerType: 'MANUAL' }) })).json()
console.log('[RUN]', JSON.stringify(run).slice(0, 400))