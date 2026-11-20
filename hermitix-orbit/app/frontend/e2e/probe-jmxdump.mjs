const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const res = await (await fetch(base + '/api/v1/projects/pay/performance/scenarios/34/script', { headers: { Authorization: 'Bearer ' + token } })).json()
const content = res.data?.content ?? ''
const lines = content.split('\n')
lines.forEach((l, i) => { if (/ThreadGroup|hashTree|LoopController/.test(l) && i < 40) console.log((i + 1) + '| ' + l.trim().slice(0, 120)) })