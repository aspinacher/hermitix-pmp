# -*- coding: utf-8 -*-
import io
ct = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java"
with io.open(ct, encoding="utf-8") as f:
    text = f.read()
BS = chr(92)
DQ = chr(34)
bad = 'results.replace(' + DQ + DQ + ', ' + DQ + BS + BS + BS + BS + DQ + BS + DQ + DQ + ')'
good = 'results.replace(' + DQ + DQ + ', ' + DQ + BS + BS + DQ + DQ + ')'
assert bad in text, "bad pattern missing: " + repr(bad)
text = text.replace(bad, good, 1)
with io.open(ct, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("replace arg fixed")
