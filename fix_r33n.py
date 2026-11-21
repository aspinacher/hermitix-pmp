# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
DQ = chr(34)
def J(parts):
    # parts: python list, 每个 str 内用 {D} 表示 Java 双引号、{B} 表示反斜杠
    return None
line1 = '    private long runWithPendingStep(long nodeId) throws Exception {\n'
line2 = '        // S-309 R3-3：Run 资源——spec{pipelineId:1, pipelineName:p}，status{phase:RUNNING, results, ...}\n'
line3 = '        String results = "[{' + BS + DQ + 'seq' + BS + DQ + ':1,' + BS + DQ + 'nodeId' + BS + DQ + ':" + nodeId\n'
line4 = '                + ",' + BS + DQ + 'actionName' + BS + DQ + ':' + BS + DQ + 'echo' + BS + DQ + ',' + BS + DQ + 'targetName' + BS + DQ + ':' + BS + DQ + 'n' + BS + DQ + ',' + BS + DQ + 'status' + BS + DQ + ':' + BS + DQ + 'PENDING' + BS + DQ + '}]";\n'
line5 = '        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status,"\n'
line6 = '                + " generation, uid, creator, create_time, modify_time)"\n'
line7 = "                + " values ('Run', concat('run-', replace(uuid(), '-', '')), 'default', null,"\n"
line8 = "                + " json_object('pipelineId', 1, 'pipelineName', 'p'),"\n"
line9 = "                + " json_object('phase', 'RUNNING', 'results', ?, 'passed', 0, 'failed', 0,"\n"
line10 = "                + " 'triggerBy', 'alice', 'startTime', ''),"\n"
line11 = "                + " 1, replace(uuid(), '-', ''), 'test', now(6), now(6))", List.of(results));\n"
line12 = '    }\n'
new_block = [line1, line2, line3, line4, line5, line6, line7, line8, line9, line10, line11, line12]
assert "ops_run" in lines[112], "unexpected block: " + lines[112]
lines[109:115] = new_block
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("seed rewritten")
