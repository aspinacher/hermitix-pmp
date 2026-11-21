# -*- coding: utf-8 -*-
import io, re
at = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsAgentHandlerTests.java"
with io.open(at, encoding="utf-8") as f:
    lines = f.readlines()
# 找到 "Map<String, Object> runRow = db.one(\"select status, results from ops_run" 行，整块替换三行
out = []
i = 0
replaced = False
while i < len(lines):
    line = lines[i]
    if "select status, results from ops_run" in line and not replaced:
        # 当前行 + 下一行断言两行（runRow.get status / runRow.get results）
        # 找到后续以 runRow.get 开头的行数
        j = i + 1
        block = [line]
        while j < len(lines) and "runRow.get" in lines[j]:
            block.append(lines[j])
            j += 1
        out.append('        Map<String, Object> run = runRow(runId);\n')
        for b in block[1:]:
            out.append(b.replace("runRow", "run"))
        i = j
        replaced = True
        continue
    out.append(line)
    i += 1
print("replaced:", replaced)
with io.open(at, "w", encoding="utf-8", newline="") as f:
    f.writelines(out)
print("done")
