# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
for i, l in enumerate(lines):
    if "PROBE status=" in l and "row status" not in l:
        # 在打印处加 BS 可视化
        old = 'System.out.println("PROBE status=" + db.one('
        new = ('System.out.println("PROBE status-bsvis=" + db.one(')
        lines[i] = l.replace(old, new, 1)
        # 在同一行末尾追加 BS 可视化版本
        tail = l.rstrip(chr(10))
        vis = tail.replace('PROBE status=', 'PROBE status-vis=')
        # 在 .get("status") 后套 .replace(backslash, "<BS>")
        vis = vis.replace('.get("status"));', '.get("status")).replace(' + chr(39) + BS + BS + chr(39) + ', ' + chr(39) + '<BS>' + chr(39) + '));')
        lines[i] = lines[i] + vis + chr(10)
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("vis probe added")
