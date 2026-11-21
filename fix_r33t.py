# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    lines = f.readlines()
with io.open("fix_block.txt", encoding="utf-8") as f:
    block = f.read().splitlines(True)
start = None
end = None
for i, l in enumerate(lines):
    if "private long runWithPendingStep" in l:
        start = i
    if start is not None and l.strip() == "}" and i > start:
        end = i + 1
        break
assert start is not None, "method not found"
lines[start:end] = block
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.writelines(lines)
print("seed rewritten via block file")
