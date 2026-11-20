const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token }
const projects = await (await fetch(base + '/api/v1/projects', { headers: h })).json()
const proj = (projects.data?.list ?? projects.data ?? [])[0]
const run = await (await fetch(base + '/api/v1/projects/' + proj.slug + '/performance/perf-plans/1/run', { method: 'POST', headers: h, body: JSON.stringify({ triggerType: 'MANUAL' }) })).json()
console.log('[RUN]', JSON.stringify(run.data ?? run).slice(0, 120))