# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if 'contains("PENDING"), ' in l and "PROBE" not in l:
        indent = "        "
        probe = indent + 'System.out.println("PROBE flat results=" + String.valueOf(run.get("results")));\n'
        lines[i] = probe + l
        print("probe inserted before line", i + 1)
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("done")
