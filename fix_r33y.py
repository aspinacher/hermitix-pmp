# -*- coding: utf-8 -*-
import io
ah = "hermitix-orbit/app/plugins/ops/com/bb_docs/hermitix/orbit/ops/OpsAgentHandler.java"
with io.open(ah, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if "private static List<Long> runningRunIds(ScriptContext ctx)" in l:
        # 在方法体内第一行插探针
        lines[i+1] = lines[i+1] + '        System.out.println("PROBE listAll rows=" + ctx.db.list(ctx.sql("run.listAll")).size());\n'
        break
with io.open(ah, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("probe4 added")
