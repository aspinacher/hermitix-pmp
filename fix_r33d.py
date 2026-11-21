# -*- coding: utf-8 -*-
import io
ph = "hermitix-orbit/app/plugins/ops/com/bb_docs/hermitix/orbit/ops/OpsPipelineHandler.java"
with io.open(ph, encoding="utf-8") as f:
    text = f.read()
old = '"triggerBy", OpsSupport.operator(ctx), "startTime", now))),'
new = '"triggerBy", OpsSupport.operator(ctx), "startTime", now)),'
assert old in text, "pattern not found"
text = text.replace(old, new, 1)
with io.open(ph, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("fixed")
