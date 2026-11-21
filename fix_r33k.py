# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    text = f.read()
q = chr(34)
bs = chr(92)
good1 = 'contains(' + bs + q + 'status' + bs + q + ':' + bs + q + 'PENDING' + bs + q + ')'
good2 = 'contains(' + bs + q + 'status' + bs + q + ':' + bs + q + 'RUNNING' + bs + q + ')'
bad1 = 'contains(' + q + q + 'status' + q + ':' + q + 'PENDING' + q + q + ')'
bad2 = 'contains(' + q + q + 'status' + q + ':' + q + 'RUNNING' + q + q + ')'
assert bad1 in text and bad2 in text, "patterns missing"
text = text.replace(bad1, good1).replace(bad2, good2)
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("quotes fixed")
