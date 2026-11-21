# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if "Map<String, Object> run = OpsSupport.flattenRun(db.one(" in l and "PROBE row" not in l:
        indent = "        "
        probe = (indent + 'System.out.println("PROBE row status=" + db.one("select id, name, labels, spec, status'
            + ' from ops_resource where kind = ' + chr(39) + 'Run' + chr(39) + ' and id = ?", List.of(runId)).get("status"));\n')
        lines[i] = probe + l
        print("row probe added before line", i + 1)
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("done")
