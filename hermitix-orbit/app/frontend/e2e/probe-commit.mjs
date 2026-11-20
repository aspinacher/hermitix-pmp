const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const h = { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token }
const projects = await (await fetch(base + '/api/v1/projects', { headers: h })).json()
const proj = (projects.data?.list ?? projects.data ?? [])[0]
const scope = (p) => base + '/api/v1/projects/' + proj.slug + '/performance' + p
const commit = await (await fetch(scope('/scenarios/34/script/commit'), { method: 'POST', headers: h, body: JSON.stringify({ comment: 'JMX 自愈版（guiclass 合成）' }) })).json()
console.log('[COMMIT]', JSON.stringify(commit).slice(0, 250))