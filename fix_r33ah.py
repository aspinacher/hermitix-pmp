# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
lines = [l for l in lines if "PROBE flat" not in l]
# 在 flattenRun 声明行后插探针
for i, l in enumerate(lines):
    if "Map<String, Object> run = OpsSupport.flattenRun(db.one(" in l:
        # 找到该语句结束行（List.of(runId)));）
        j = i
        while "List.of(runId));" not in lines[j]:
            j += 1
        lines[j] = lines[j] + '        System.out.println("PROBE flat results=" + run.get("results"));\n'
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("probe6 repositioned")
