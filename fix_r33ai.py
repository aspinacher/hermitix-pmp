# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
# 删掉错位的 probe flat 行
lines = [l for l in lines if "PROBE flat" not in l]
# 在 flattenRun 声明语句后插探针（该语句以 List.of(runId))); 结尾）
for i, l in enumerate(lines):
    if "Map<String, Object> run = OpsSupport.flattenRun(db.one(" in l:
        j = i
        while j < len(lines) and "List.of(runId));" not in lines[j]:
            j += 1
        if j < len(lines):
            lines[j] = lines[j].rstrip("\n") + '\n        System.out.println("PROBE flat results=" + run.get("results"));\n'
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("probe repositioned")
