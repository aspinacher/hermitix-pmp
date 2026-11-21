# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
DQ = chr(34)
for i, l in enumerate(lines):
    if "String status =" in l and "results.replace" in l:
        # 目标 Java：results.replace(DQ, BS BS DQ)  →  源码写法 DQ BS BS DQ DQ
        old_frag = "results.replace(" + DQ + DQ + ", "
        rest = l[l.index(old_frag) + len(old_frag):]
        # rest 现在是 坏参数 + DQ + ) + 逗号后续；直接重建整行
        newline = ("        String status = " + DQ + "{" + BS + DQ + "phase" + BS + DQ + ":" + BS + DQ + "RUNNING"
            + BS + DQ + "," + BS + DQ + "results" + BS + DQ + ":" + BS + DQ + DQ + '"'
            + " + results.replace(" + DQ + DQ + ", " + DQ + BS + BS + DQ + DQ + ') + "'
            + "," + BS + DQ + "passed" + BS + DQ + ":0," + BS + DQ + "failed" + BS + DQ + ":0,"
            + BS + DQ + "triggerBy" + BS + DQ + ":" + BS + DQ + "alice" + BS + DQ + ","
            + BS + DQ + "startTime" + BS + DQ + ":" + BS + DQ + BS + DQ + '}"' + ";" + chr(10))
        lines[i] = newline
        print("line rebuilt:", newline.strip()[:80])
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("done")
