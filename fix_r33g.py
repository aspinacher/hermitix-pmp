# -*- coding: utf-8 -*-
import io

# ① OpsClaimTests：守卫键改成还存在的 run.updateStatus（run.claimStep 已退役）
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    text = f.read()
old = 'if (!SqlCatalog.keys().contains("run.claimStep")) {'
new = 'if (!SqlCatalog.keys().contains("run.updateStatus")) {'
assert old in text, "claim guard not found"
text = text.replace(old, new, 1)
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("OK: claim guard")

# ② OpsAgentHandlerTests：addRunningRun 切 Run 资源 + 三处 ops_run 直读切资源
at = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsAgentHandlerTests.java"
with io.open(at, encoding="utf-8") as f:
    text = f.read()

pairs = [
  # addRunningRun → Run 资源插入（pipelineId 固定 1，与原 SQL 一致）
  ('''    private static long addRunningRun(String pipelineName, String steps) {
        return db.insert("insert into ops_run (pipeline_id, pipeline_name, status, results, passed, failed,"
                        + " trigger_by, start_time) values (1, ?, 'RUNNING', ?, 0, 0, 'alice', '2026-11-05')",
                List.of(pipelineName, steps));
    }''',
   '''    private static long addRunningRun(String pipelineName, String steps) {
        // S-309 R3-3：Run 资源——spec{pipelineId:1, pipelineName}，status{phase:RUNNING, results, ...}
        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status,"
                + " generation, uid, creator, create_time, modify_time)"
                + " values ('Run', concat('run-', replace(uuid(), '-', '')), 'default', null,"
                + " json_object('pipelineId', 1, 'pipelineName', ?),"
                + " json_object('phase', 'RUNNING', 'results', ?, 'passed', 0, 'failed', 0,"
                + " 'triggerBy', 'alice', 'startTime', '2026-11-05'),"
                + " 1, replace(uuid(), '-', ''), 'test', now(6), now(6))",
                List.of(pipelineName, steps));
    }

    /** 读一条 Run 资源并拍平（旧 ops_run 行形状）。 */
    private static Map<String, Object> runRow(long runId) {
        return OpsSupport.flattenRun(db.one("select id, name, labels, spec, status from ops_resource"
                + " where kind = 'Run' and id = ?", List.of(runId)));
    }'''),
  # claim 占位断言：ops_run → Run 资源
  ('''        assertTrue(String.valueOf(db.one("select results from ops_run where id = ?", List.of(runId)).get("results"))
                .contains("RUNNING"), "占位已落库（CAS 回写）");''',
   '''        assertTrue(String.valueOf(runRow(runId).get("results"))
                .contains("RUNNING"), "占位已落库（读改写回写）");'''),
  # 收敛断言：ops_run → Run 资源
  ('''        Map<String, Object> runRow = db.one("select status, results from ops_run where id = ?", List.of(runId));
        assertEquals("SUCCESS", runRow.get("status"), "run 不再停在 RUNNING");
        assertTrue(String.valueOf(runRow.get("results")).contains("\"status\":\"SUCCESS\""));''',
   '''        Map<String, Object> run = runRow(runId);
        assertEquals("SUCCESS", run.get("status"), "run 不再停在 RUNNING");
        assertTrue(String.valueOf(run.get("results")).contains("\"status\":\"SUCCESS\""));'''),
  # 非零退出断言
  ('''        assertEquals("FAILED", db.one("select status from ops_run where id = ?", List.of(runId)).get("status"));''',
   '''        assertEquals("FAILED", runRow(runId).get("status"));'''),
]
for old, new in pairs:
    if old in text:
        text = text.replace(old, new, 1)
        print("OK: " + old[:44].replace("\n", "|"))
    else:
        print("MISS: " + old[:44].replace("\n", "|"))
with io.open(at, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("done")
