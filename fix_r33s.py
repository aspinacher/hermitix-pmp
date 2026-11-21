# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
BS = chr(92)
DQ = chr(39)
EQ = BS + DQ          # Java 转义引号：反斜杠+双引号（源码里不出现该两字符序列）
def Q(s):
    return chr(34) + s + chr(34)   # Java 字符串字面量包裹
line1 = '    private long runWithPendingStep(long nodeId) throws Exception {' + chr(10)
line2 = '        // S-309 R3-3：Run 资源——status JSON 在 Java 侧拼整串、按普通 ? 落 text 列' + chr(10)
line3 = '        // 教训：H2 json_object 的 ? 参数若是含 JSON 的字符串会被剥掉括号，不能这么传' + chr(10)
results_expr = '        String results = ' + Q('[{EQseqEQ:1,EQnodeEQ' + ':')
# 为避免再踩转义，逐段拼接：
r1 = Q('[')
r2 = '+ EQ + ' + Q('seq') + ' + EQ + ' + Q(':1,') + ' + EQ + ' + Q('node') + ' + EQ + '
r3 = Q(':' ) + ' + nodeId'
results_line = '        String results = ' + Q('[') + ' + EQ + ' + Q('seq') + ' + EQ + ' + Q(':1,') + ' + EQ + ' + Q('node') + ' + EQ + ' + Q(':') + ' + nodeId' + chr(10)
results_line2 = '                + ' + Q(',') + ' + EQ + ' + Q('action') + ' + EQ + ' + Q(':') + ' + EQ + ' + Q('echo') + ' + EQ + ' + Q(',') + ' + EQ + ' + Q('status') + ' + EQ + ' + Q(':') + ' + EQ + ' + Q('PENDING') + ' + EQ + ' + Q('}]') + ';' + chr(10)
status_line = '        String status = ' + Q('{') + ' + EQ + ' + Q('phase') + ' + EQ + ' + Q(':') + ' + EQ + ' + Q('RUNNING') + ' + EQ + ' + Q(',') + ' + EQ + ' + Q('results') + ' + EQ + ' + Q(':') + ' + results + ',' + ' + EQ + ' + Q('passed') + ' + EQ + ' + Q(':0,') + ' + EQ + ' + Q('failed') + ' + EQ + ' + Q(':0,') + ' + EQ + ' + Q('trigger') + ' + EQ + ' + Q(':') + ' + EQ + ' + Q('alice') + ' + EQ + ' + Q(',') + ' + EQ + ' + Q('start') + ' + EQ + ' + Q(':') + ' + EQ + ' + EQ + ' + Q('}') + ';' + chr(10)
line7 = '        return db.insert(' + Q('insert into ops_resource (kind, name, namespace, labels, spec, status, generation, uid, creator, create_time, modify_time) values (' + chr(39) + 'Run' + chr(39) + ', concat(' + chr(39) + 'run-' + chr(39) + ', replace(uuid(), ' + chr(39) + '-' + chr(39) + ', ' + chr(39) + chr(39) + ')), ' + chr(39) + 'default' + chr(39) + ', null, json_object(' + chr(39) + 'pipelineId' + chr(39) + ', 1, ' + chr(39) + 'pipelineName' + chr(39) + ', ' + chr(39) + 'p' + chr(39) + '), ?, 1, replace(uuid(), ' + chr(39) + '-' + chr(39) + ', ' + chr(39) + chr(39) + '), ' + chr(39) + 'test' + chr(39) + ', now(6), now(6))') + ', List.of(status));' + chr(10)
line8 = '    }' + chr(10)
new_block = [line1, line2, line3, results_line, results_line2, status_line, line7, line8]
start = None
end = None
for i, l in enumerate(lines):
    if 'private long runWithPendingStep' in l:
        start = i
    if start is not None and l.strip() == '}' and i > start:
        end = i + 1
        break
assert start is not None, 'method not found'
lines[start:end] = new_block
with io.open(ct, 'w', encoding='utf-8', newline='') as f:
    f.writelines(lines)
print('seed rewritten v7')
