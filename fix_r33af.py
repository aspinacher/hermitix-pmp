# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
DQ = chr(34)
first_arg = DQ + BS + DQ + DQ                # Java "\||" → 字符 "（源码：引号 反斜杠 引号 引号）
second_arg = DQ + BS + BS + BS + DQ + DQ     # Java 源码三反斜杠+引号 → 字符串 "
newline = ("        String status = " + DQ + "{" + BS + DQ + "phase" + BS + DQ + ":" + BS + DQ + "RUNNING"
    + BS + DQ + "," + BS + DQ + "results" + BS + DQ + ":" + BS + DQ + DQ + " +"
    + " results.replace(" + first_arg + ", " + second_arg + ") + " + DQ
    + "," + BS + DQ + "passed" + BS + DQ + ":0," + BS + DQ + "failed" + BS + DQ + ":0,"
    + BS + DQ + "triggerBy" + BS + DQ + ":" + BS + DQ + "alice" + BS + DQ + ","
    + BS + DQ + "startTime" + BS + DQ + ":" + BS + DQ + BS + DQ + "}" + DQ + ";" + chr(10))
for i, l in enumerate(lines):
    if "String status =" in l and "results.replace" in l:
        lines[i] = newline
        print("line", i + 1, "rebuilt v4")
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("done")
