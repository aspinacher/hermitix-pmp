# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
DQ = chr(34)
line1 = '    private long runWithPendingStep(long nodeId) throws Exception {' + chr(10)
line2 = '        // S-309 R3-3：Run 资源——spec{pipelineId:1, pipelineName:p}，status{phase:RUNNING, results, ...}' + chr(10)
line3 = '        String results = "[' + BS + DQ + 'seq' + BS + DQ + ':1,' + BS + DQ + 'nodeId' + BS + DQ + ':" + nodeId' + chr(10)
line4 = '                + ",' + BS + DQ + 'actionName' + BS + DQ + ':' + BS + DQ + 'echo' + BS + DQ + ',' + BS + DQ + 'targetName' + BS + DQ + ':' + BS + DQ + 'n' + BS + DQ + ',' + BS + DQ + 'status' + BS + DQ + ':' + BS + DQ + 'PENDING' + BS + DQ + '}]";' + chr(10)
line5 = '        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status,"' + chr(10)
line6 = '                + " generation, uid, creator, create_time, modify_time)"' + chr(10)
line7 = "                + " values ('Run', concat('run-', replace(uuid(), '-', '')), 'default', null,"" + chr(10)
line8 = "                + " json_object('pipelineId', 1, 'pipelineName', 'p'),"" + chr(10)
line9 = "                + " json_object('phase', 'RUNNING', 'results', ?, 'passed', 0, 'failed', 0,"" + chr(10)
line10 = "                + " 'triggerBy', 'alice', 'startTime', ''),"" + chr(10)
line11 = "                + " 1, replace(uuid(), '-', ''), 'test', now(6), now(6))", List.of(results));" + chr(10)
line12 = '    }' + chr(10)
new_block = [line1, line2, line3, line4, line5, line6, line7, line8, line9, line10, line11, line12]
assert "ops_run" in lines[112], "unexpected block: " + lines[112]
lines[109:115] = new_block
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("seed rewritten")
