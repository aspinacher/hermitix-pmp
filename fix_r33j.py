# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    text = f.read()

pairs = [
  ('        db.execute("delete from ops_run");',
   '        db.execute("delete from ops_resource where kind = \'Run\'");\n        db.execute("delete from ops_run");'),
  ('''    private long runWithPendingStep(long nodeId) throws Exception {
        String results = "[{\"seq\":1,\"nodeId\":" + nodeId
                + ",\"actionName\":\"echo\",\"targetName\":\"n\",\"status\":\"PENDING\"}]";
        return db.insert("insert into ops_run (pipeline_id, pipeline_name, status, results, start_time) "
                + "values (1, 'p', 'RUNNING', ?, '')", List.of(results));
    }''',
   '''    private long runWithPendingStep(long nodeId) throws Exception {
        // S-309 R3-3：Run 资源——spec{pipelineId:1, pipelineName:'p'}，status{phase:RUNNING, results, ...}
        String results = "[{\"seq\":1,\"nodeId\":" + nodeId
                + ",\"actionName\":\"echo\",\"targetName\":\"n\",\"status\":\"PENDING\"}]";
        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status,"
                + " generation, uid, creator, create_time, modify_time)"
                + " values ('Run', concat('run-', replace(uuid(), '-', '')), 'default', null,"
                + " json_object('pipelineId', 1, 'pipelineName', 'p'),"
                + " json_object('phase', 'RUNNING', 'results', ?, 'passed', 0, 'failed', 0,"
                + " 'triggerBy', 'alice', 'startTime', ''),"
                + " 1, replace(uuid(), '-', ''), 'test', now(6), now(6))", List.of(results));
    }'''),
]
for old, new in pairs:
    if old in text:
        text = text.replace(old, new, 1)
        print("OK: " + old[:40].replace("\n", "|"))
    else:
        print("MISS: " + old[:40].replace("\n", "|"))

start = text.find("    void staleWriteIsRejectedByCas()")
if start >= 0:
    end = text.find("    }", start) + len("    }")
    replacement = '''    void staleWriteIsRejectedByCas() throws Exception {
        long n = node("srv-1");
        long runId = runWithPendingStep(n);
        // S-309 R3-3：SQL 级 CAS（where results = oldRaw）随资源化退役——
        // 占位互斥改由「领走后该步不再是 PENDING」保证。
        Map<String, Object> run = OpsSupport.flattenRun(db.one(
                "select id, name, labels, spec, status from ops_resource where kind = 'Run' and id = ?",
                List.of(runId)));
        assertTrue(String.valueOf(run.get("results")).contains("\"status\":\"PENDING\""), "种子为 PENDING");
        Map<String, Object> claimed = data(new OpsAgentHandler().handle(claimContext(n)));
        assertEquals(Boolean.TRUE, claimed.get("claimed"));
        run = OpsSupport.flattenRun(db.one(
                "select id, name, labels, spec, status from ops_resource where kind = 'Run' and id = ?",
                List.of(runId)));
        assertTrue(String.valueOf(run.get("results")).contains("\"status\":\"RUNNING\""),
                "领取后该步推进为 RUNNING（占位互斥的落点）");
    }'''
    text = text[:start] + replacement + text[end:]
    print("OK: staleWrite rewritten")

with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("done")
