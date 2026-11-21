# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
Q = chr(34)
def L(s):
    return s.replace("BSLASH", BS).replace("QUOT", Q) + "\n"
new_block = [
    L('    private long runWithPendingStep(long nodeId) throws Exception {'),
    L('        // S-309 R3-3：Run 资源——spec{pipelineId:1, pipelineName:p}，status{phase:RUNNING, results, ...}'),
    L('        String results = "[{BSLASHQUOTseqBSLASHQUOT:1,BSLASHQUOTnodeIdBSLASHQUOT:" + nodeId'),
    L('                + ",BSLASHQUOTactionNameBSLASHQUOT:BSLASHQUOTechoBSLASHQUOT,BSLASHQUOTtargetNameBSLASHQUOT:BSLASHQUOTnBSLASHQUOT,BSLASHQUOTstatusBSLASHQUOT:BSLASHQUOTPENDINGBSLASHQUOT}]";'),
    L('        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status,"'),
    L('                + " generation, uid, creator, create_time, modify_time)"'),
    L("                + " values ('Run', concat('run-', replace(uuid(), '-', '')), 'default', null,""),
    L("                + " json_object('pipelineId', 1, 'pipelineName', 'p'),""),
    L("                + " json_object('phase', 'RUNNING', 'results', ?, 'passed', 0, 'failed', 0,""),
    L("                + " 'triggerBy', 'alice', 'startTime', ''),""),
    L("                + " 1, replace(uuid(), '-', ''), 'test', now(6), now(6))", List.of(results));"),
    L('    }'),
]
assert "ops_run" in lines[112], "unexpected block: " + lines[112]
lines[109:115] = new_block
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("runWithPendingStep rewritten")
