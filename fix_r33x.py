# -*- coding: utf-8 -*-
import io
ah = "hermitix-orbit/app/plugins/ops/com/bb_docs/hermitix/orbit/ops/OpsAgentHandler.java"
with io.open(ah, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if 'List<Map<String, Object>> steps = stepsOf(run.get("results"));' in l and "PROBE" not in l:
        lines[i] = l + '            System.out.println("PROBE claim run=" + runId + " status=" + run.get("status") + " results=" + String.valueOf(run.get("results")).substring(0, Math.min(80, String.valueOf(run.get("results")).length())) + " steps=" + steps.size());\n'
        break
with io.open(ah, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("probe3 added")
