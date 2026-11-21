# -*- coding: utf-8 -*-
import io
ah = "hermitix-orbit/app/plugins/ops/com/bb_docs/hermitix/orbit/ops/OpsAgentHandler.java"
with io.open(ah, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if 'PROBE listAll rows' in l:
        lines[i] = l + '        for (Map<String, Object> pr : ctx.db.list(ctx.sql("run.listAll"))) { System.out.println("PROBE row status-raw=" + String.valueOf(pr.get("status")).substring(0, Math.min(60, String.valueOf(pr.get("status")).length())) + " flat=" + OpsSupport.flattenRun(pr).get("status")); }\n'
        break
with io.open(ah, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("probe5 added")
