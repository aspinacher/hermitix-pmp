# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if "PROBE status=" in l and "PROBE flat" not in l:
        lines[i] = l + '        System.out.println("PROBE flat results=" + run.get("results"));\n'
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("probe6 added")
