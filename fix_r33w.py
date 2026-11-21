# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
for i, l in enumerate(lines):
    if "Map<String, Object> first = data(new OpsAgentHandler().handle(claimContext(n)));" in l and "PROBE" not in l:
        lines[i] = l + '        System.out.println("PROBE first=" + first + " runList=" + db.one("select count(*) as c from ops_resource where kind = ' + chr(39) + 'Run' + chr(39) + '").get("c"));\n'
        break
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("probe2 added")
