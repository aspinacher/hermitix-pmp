const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const h = { Authorization: 'Bearer ' + token }
const projects = await (await fetch(base + '/api/v1/projects', { headers: h })).json()
const proj = (projects.data?.list ?? projects.data ?? [])[0]
const scope = (p) => base + '/api/v1/projects/' + proj.slug + '/performance' + p
const recs = await (await fetch(scope('/perf-records'), { headers: h })).json()
const list = recs.data?.list ?? recs.data ?? []
console.log('[RECORDS]', JSON.stringify(list).slice(0, 900))