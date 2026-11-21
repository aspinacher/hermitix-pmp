# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
DQ = chr(34)
line1 = '    private long runWithPendingStep(long nodeId) throws Exception {' + chr(10)
line2 = '        // S-309 R3-3：Run 资源——status JSON 在 Java 侧拼整串、按普通 ? 落 text 列' + chr(10)
line3 = '        // （教训：H2 json_object 的 ? 参数若是含 JSON 的字符串会被剥掉 [{} ]，不能这么传）' + chr(10)
line4 = '        String results = "[{' + BS + DQ + 'seq' + BS + DQ + ':1,' + BS + DQ + 'nodeId' + BS + DQ + ':" + nodeId' + chr(10)
line5 = '                + ",' + BS + DQ + 'actionName' + BS + DQ + ':' + BS + DQ + 'echo' + BS + DQ + ',' + BS + DQ + 'targetName' + BS + DQ + ':' + BS + DQ + 'n' + BS + DQ + ',' + BS + DQ + 'status' + BS + DQ + ':' + BS + DQ + 'PENDING' + BS + DQ + '}]";' + chr(10)
line6 = '        String status = "{' + BS + DQ + 'phase' + BS + DQ + ':' + BS + DQ + 'RUNNING' + BS + DQ + ',' + BS + DQ + 'results' + BS + DQ + ':" + results + "," + BS + DQ + 'passed' + BS + DQ + ':0,' + BS + DQ + 'failed' + BS + DQ + ':0,' + BS + DQ + 'triggerBy' + BS + DQ + ':' + BS + DQ + 'alice' + BS + DQ + ',' + BS + DQ + 'startTime' + BS + DQ + ':' + BS + DQ + BS + DQ + '}";' + chr(10)
line7 = '        return db.insert("insert into ops_resource (kind, name, namespace, labels, spec, status,' + chr(10)
line8 = '                + " generation, uid, creator, create_time, modify_time)"' + chr(10)
line9 = '                + " values (' + chr(39) + 'Run' + chr(39) + ', concat(' + chr(39) + 'run-' + chr(39) + ', replace(uuid(), ' + chr(39) + '-' + chr(39) + ', ' + chr(39) + chr(39) + ')), ' + chr(39) + 'default' + chr(39) + ', null,"' + chr(10)
line10 = '                + " json_object(' + chr(39) + 'pipelineId' + chr(39) + ', 1, ' + chr(39) + 'pipelineName' + chr(39) + ', ' + chr(39) + 'p' + chr(39) + '), ?,"' + chr(10)
line11 = '                + " 1, replace(uuid(), ' + chr(39) + '-' + chr(39) + ', ' + chr(39) + chr(39) + '), ' + chr(39) + 'test' + chr(39) + ', now(6), now(6))", List.of(status));' + chr(10)
line12 = '    }' + chr(10)
new_block = [line1, line2, line3, line4, line5, line6, line7, line8, line9, line10, line11, line12]
start = None
end = None
for i, l in enumerate(lines):
    if "private long runWithPendingStep" in l:
        start = i
    if start is not None and l.strip() == "}" and i > start:
        end = i + 1
        break
assert start is not None, "method not found"
lines[start:end] = new_block
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("seed rewritten v6")
