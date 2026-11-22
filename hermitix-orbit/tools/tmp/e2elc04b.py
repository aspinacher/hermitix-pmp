# -*- coding: utf-8 -*-
# LC-04 e2e（幂等版）：基线重复设置应幂等返回
import json, urllib.request, urllib.error, urllib.parse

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
out = []
B = '/api/v1/projects/pay/functional'
REF = 'docs/08_功能设计/lifecycle/03_需求RTM视图.md'

# ① 评审登记（PASS + 2 意见）
res = req('POST', B + '/reviews', {'targetType': 'DESIGN', 'targetRef': REF,
                                   'conclusion': 'PASS', 'participants': 'admin',
                                   'opinions': ['意见A', '意见B']})
out.append(('review.register', res.get('code'), 'opinions=' + str(len((res.get('data') or {}).get('opinions') or []))))
rid1 = (res.get('data') or {}).get('id')

# ② 驳回无意见 → 1001
res = req('POST', B + '/reviews', {'targetType': 'DOC', 'targetRef': 'x.md', 'conclusion': 'REJECT'})
out.append(('reject.noopinion', res.get('code'), str(res.get('message'))[:26]))

# ③ 基线设置（幂等×2）
res = req('POST', B + '/baselines', {'targetType': 'DESIGN', 'targetRef': REF, 'baselineTag': 'B2'})
out.append(('baseline.set1', res.get('code'), 'rows=' + str(len(res.get('data') or []))))
res = req('POST', B + '/baselines', {'targetType': 'DESIGN', 'targetRef': REF, 'baselineTag': 'B2'})
out.append(('baseline.set2.idempotent', res.get('code'), 'rows=' + str(len(res.get('data') or []))))

# ④ 基线查询
q = urllib.parse.urlencode({'targetType': 'DESIGN', 'targetRef': REF})
res = req('GET', B + '/baselines?' + q)
rows = res.get('data') or []
tags = sorted(str(r.get('baselineTag')) for r in rows)
out.append(('baseline.query', res.get('code'), 'rows=' + str(len(rows)) + ' tags=' + ','.join(tags)))

# ⑤ 清理
req('DELETE', B + '/reviews/' + str(rid1))
io = __import__('io')
io.open(r'D:/workspace/hermitix-pmp/hermitix-orbit/tools/tmp/lc04e2e.txt', 'w', encoding='utf-8').write(
    chr(10).join(a + ' code=' + str(b) + ' ' + c for a, b, c in out))
print('done')
