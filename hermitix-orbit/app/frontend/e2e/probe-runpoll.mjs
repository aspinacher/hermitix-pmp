const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const h = { Authorization: 'Bearer ' + token }
const projects = await (await fetch(base + '/api/v1/projects', { headers: h })).json()
const proj = (projects.data?.list ?? projects.data ?? [])[0]
const scope = (p) => base + '/api/v1/projects/' + proj.slug + '/performance' + p
for (let i = 0; i < 10; i++) {
  await new Promise(r => setTimeout(r, 5000))
  const runs = await (await fetch(scope('/perf-plans/1/runs'), { headers: h })).json()
  const runsData = runs.data ?? runs
  console.log('[RUNS]', JSON.stringify(runsData).slice(0, 400))
  if (JSON.stringify(runsData).includes('SUCCESS') || JSON.stringify(runsData).includes('FAILED') || JSON.stringify(runsData).includes('RUNNING')) break
}
// 执行单详情
const execs = await (await fetch(scope('/perf-records'), { headers: h })).json()
console.log('[RECORDS]', JSON.stringify(execs.data ?? execs).slice(0, 500))