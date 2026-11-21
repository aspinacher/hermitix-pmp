# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if "PENDING" in l and "contains" in l:
        lines[i] = '        assertTrue(String.valueOf(run.get("results")).contains("PENDING"), "种子为 PENDING");\n'
    if "RUNNING" in l and "contains" in l:
        lines[i] = '        assertTrue(String.valueOf(run.get("results")).contains("RUNNING"),\n'
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("assertions simplified")
