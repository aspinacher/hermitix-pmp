# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    text = f.read()
q = chr(34)
bs = chr(92)
# 现状（文件内）：contains( \" status \" : \" PENDING \" )  —— 反斜杠后面没有引号包裹
bad1 = 'contains(' + bs + q + 'status' + bs + q + ':' + bs + q + 'PENDING' + bs + q + ')'
bad2 = 'contains(' + bs + q + 'status' + bs + q + ':' + bs + q + 'RUNNING' + bs + q + ')'
# 目标（Java 源码内）：contains("\"status\":\"PENDING\"")
good1 = 'contains(' + q + bs + q + 'status' + bs + q + ':' + bs + q + 'PENDING' + bs + q + q + ')'
good2 = 'contains(' + q + bs + q + 'status' + bs + q + ':' + bs + q + 'RUNNING' + bs + q + q + ')'
assert bad1 in text and bad2 in text, "patterns missing"
text = text.replace(bad1, good1).replace(bad2, good2)
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("java quotes fixed")
