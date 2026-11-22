# -*- coding: utf-8 -*-
# 拿 baseline.set 的异常堆栈（traceId 关联）
import json, urllib.request, urllib.error, urllib.parse, subprocess

BASE = 'http://localhost:8080'
TOKEN = None

def req(method, path, body=None):
    r = urllib.request.Request(BASE + path, method=method)
    r.add_header('Content-Type', 'application/json')
    if TOKEN:
        r.add_header('Authorization', 'Bearer ' + TOKEN)
    data = json.dumps(body).encode() if body is not None else None
    try:
        with urllib.request.urlopen(r, data, timeout=30) as resp:
            return json.load(__import__('io').BytesIO(resp.read()))
    except urllib.error.HTTPError as e:
        return json.load(__import__('io').BytesIO(e.read()))

res = req('POST', '/api/v1/auth/login', {'username': 'admin', 'password': 'Admin@123456'})
TOKEN = (res.get('data') or {}).get('accessToken', '')

REF = 'docs/08_功能设计/lifecycle/03_需求RTM视图.md'
res = req('POST', '/api/v1/projects/pay/functional/baselines',
          {'targetType': 'DESIGN', 'targetRef': REF, 'baselineTag': 'B9'})
tid = res.get('traceId')

r = subprocess.run(['docker', 'logs', 'hermitix-orbit-app-1', '--tail', '200'],
                  capture_output=True, text=True, timeout=30)
lines = (r.stdout + r.stderr).split(chr(10))
out = []
capture = False
for ln in lines:
    if tid in ln:
        capture = True
    if capture:
        out.append(ln.strip()[:165])
        if len(out) > 22:
            break
io = __import__('io')
io.open(r'D:/workspace/hermitix-pmp/hermitix-orbit/tools/tmp/trace.txt', 'w', encoding='utf-8').write(
    'tid=' + str(tid) + chr(10) + (chr(10).join(out) or 'NO-TRACE'))
print('tid=', tid)
