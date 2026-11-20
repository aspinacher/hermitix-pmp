const base = 'http://localhost:8080'
import { readFileSync } from 'node:fs'
// 登录拿 token（表单与登录页同款）
const loginRes = await fetch(base + '/api/v1/auth/login', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ username: 'admin', password: 'Admin@123456' }) })
const loginBody = await loginRes.json()
const token = loginBody.data?.accessToken ?? loginBody.data?.token
if (!token) { console.log('[FAIL] 登录失败', JSON.stringify(loginBody).slice(0, 150)); process.exit(1) }
console.log('[OK] 登录')
for (const p of ['D:/workspace/hermitix-pmp/.tmp/engine-packs/apache-jmeter-5.6.3.zip', 'D:/workspace/hermitix-pmp/.tmp/engine-packs/temurin17-jre.tar.gz']) {
  const buf = readFileSync(p)
  const form = new FormData()
  form.append('file', new Blob([buf]), p.split('/').pop())
  const kind = p.includes('jmeter') ? 'jmeter' : 'jdk'
  form.append('kind', kind)
  const res = await fetch(base + '/api/v1/engine-packs', { method: 'POST', headers: { Authorization: 'Bearer ' + token }, body: form })
  const body = await res.json()
  console.log('[UP]', p.split('/').pop(), res.status, JSON.stringify(body).slice(0, 200))
}