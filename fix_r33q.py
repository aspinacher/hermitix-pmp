# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    text = f.read()
BS = chr(92)
DQ = chr(34)
old = '        Map<String, Object> run = OpsSupport.flattenRun(db.one('
new = '        Map<String, Object> run = OpsSupport.flattenRun(db.one('
marker = 'long runId = runWithPendingStep(n);'
probe = marker + '\n        System.out.println("PROBE status=" + db.one("select status from ops_resource where kind = ' + chr(39) + 'Run' + chr(39) + ' and id = ?", List.of(runId)).get("status"));'
if probe not in text:
    text = text.replace(marker, probe, 1)
    with io.open(ct, "w", encoding="utf-8", newline="") as f:
        f.write(text)
    print("probe added")
else:
    print("probe exists")
