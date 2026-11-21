# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
DQ = chr(34)
first_arg = DQ + BS + DQ + DQ          # Java 源码 "\\"  → 字符 "
second_arg = DQ + BS + BS + DQ + DQ    # Java 源码 "\\\\" → 字符 \"
newline = ("        String status = " + DQ + "{" + BS + DQ + "phase" + BS + DQ + ":" + BS + DQ + "RUNNING"
    + BS + DQ + "," + BS + DQ + "results" + BS + DQ + ":" + BS + DQ + DQ + " +"
    + " results.replace(" + first_arg + ", " + second_arg + ") + " + DQ
    + "," + BS + DQ + "passed" + BS + DQ + ":0," + BS + DQ + "failed" + BS + DQ + ":0,"
    + BS + DQ + "triggerBy" + BS + DQ + ":" + BS + DQ + "alice" + BS + DQ + ","
    + BS + DQ + "startTime" + BS + DQ + ":" + BS + DQ + BS + DQ + "}" + DQ + ";" + chr(10))
for i, l in enumerate(lines):
    if "String status =" in l and "results.replace" in l:
        lines[i] = newline
        print("line", i + 1, "rebuilt v3")
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("done")
