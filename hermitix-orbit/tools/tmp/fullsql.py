# -*- coding: utf-8 -*-
import subprocess
r = subprocess.run(['docker', 'logs', 'hermitix-orbit-app-1', '--tail', '300'],
                  capture_output=True, text=True, timeout=30)
lines = (r.stdout + r.stderr).split(chr(10))
out = []
for ln in lines:
    if 'syntax to use near' in ln:
        out.append(ln.strip()[:400])
io = __import__('io')
io.open(r'D:/workspace/hermitix-pmp/hermitix-orbit/tools/tmp/fullsql.txt', 'w', encoding='utf-8').write(
    (chr(10).join(out[-3:])) or 'NONE')
print(len(out))
