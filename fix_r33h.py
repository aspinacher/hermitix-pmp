# -*- coding: utf-8 -*-
import io
at = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsAgentHandlerTests.java"
with io.open(at, encoding="utf-8") as f:
    text = f.read()
old = '''        Map<String, Object> runRow = db.one("select status, results from ops_run where id = ?", List.of(runId));
        assertEquals("SUCCESS", runRow.get("status"), "run 不再停在 RUNNING");
        assertTrue(String.valueOf(runRow.get("results")).contains("\"status\":\"SUCCESS\""));'''
new = '''        Map<String, Object> run = runRow(runId);
        assertEquals("SUCCESS", run.get("status"), "run 不再停在 RUNNING");
        assertTrue(String.valueOf(run.get("results")).contains("\"status\":\"SUCCESS\""));'''
if old in text:
    text = text.replace(old, new, 1)
    print("OK: runRow block")
else:
    print("MISS: runRow block")
with io.open(at, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("done")
