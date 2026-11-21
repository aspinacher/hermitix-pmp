# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
with io.open("fix_block2.txt", encoding="utf-8") as f:
    newLine = f.read()
for i, l in enumerate(lines):
    if "String status =" in l and "results.replace" in l:
        lines[i] = newLine
        print("replaced line", i + 1)
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("done")
