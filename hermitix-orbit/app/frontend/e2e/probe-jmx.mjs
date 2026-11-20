import { writeFileSync } from 'node:fs'
const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const res = await (await fetch(base + '/api/v1/projects/pay/performance/scenarios/34/script', { headers: { Authorization: 'Bearer ' + token } })).json()
writeFileSync('D:/workspace/hermitix-pmp/.tmp/w3.jmx', res.data?.content ?? '')
console.log('[JMX] saved', (res.data?.content ?? '').length, 'chars')