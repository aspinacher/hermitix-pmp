const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token }
const projects = await (await fetch(base + '/api/v1/projects', { headers: h })).json()
const proj = (projects.data?.list ?? projects.data ?? [])[0]
const scope = (p) => base + '/api/v1/projects/' + proj.slug + '/performance' + p
const run = await (await fetch(scope('/perf-plans/1/run'), { method: 'POST', headers: h, body: JSON.stringify({ triggerType: 'MANUAL' }) })).json()
console.log('[RUN]', JSON.stringify(run).slice(0, 300))
for (let i = 0; i < 8; i++) {
  await new Promise(r => setTimeout(r, 8000))
  const runs = await (await fetch(scope('/perf-plans/1/runs'), { headers: h })).json()
  const list = runs.data ?? runs
  console.log('[POLL]', JSON.stringify(list).slice(0, 260))
}