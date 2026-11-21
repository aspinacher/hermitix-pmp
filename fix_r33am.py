# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if "PROBE parsed=" in l:
        indent = "        "
        probe = (indent + 'System.out.println("PROBE parsedMap=" + OpsSupport.parseResourceJson(db.one("select id, name, labels, spec, status'
            + ' from ops_resource where kind = ' + chr(39) + 'Run' + chr(39) + ' and id = ?", List.of(runId)).get("status")));\n')
        lines[i] = probe + l
        print("parsedMap probe added")
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("done")
