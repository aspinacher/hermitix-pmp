# -*- coding: utf-8 -*-
import io
p = r'D:/workspace/hermitix-pmp/hermitix-orbit/app/modules/lifecycle/sql/lc.sql'
t = io.open(p, encoding='utf-8', errors='replace').read()
lines = t.split(chr(10))
out = []
for i, ln in enumerate(lines, 1):
    if ln.strip().startswith('-- name: baseline'):
        out.append(str(i) + ': ' + ln.strip()[:110])
io.open(r'D:/workspace/hermitix-pmp/hermitix-orbit/tools/tmp/blkeys.txt', 'w', encoding='utf-8').write(chr(10).join(out))
print(len(out))
