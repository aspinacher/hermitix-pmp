const base = 'http://localhost:8080'
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const token = (await loginRes.json()).data?.accessToken
const res = await (await fetch(base + '/api/v1/projects/pay/performance/scenarios/34/script', { headers: { Authorization: 'Bearer ' + token } })).json()
const content = res.data?.content ?? ''
console.log('[存储 JMX]', content.length, 'chars')
console.log('[ThreadGroup 行]', content.split('\n').filter(l => l.includes('<ThreadGroup')).join(' || ').slice(0, 300))
console.log('[guiclass 出现次数]', (content.match(/guiclass/g) || []).length)