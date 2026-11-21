# -*- coding: utf-8 -*-
import io
ph = "hermitix-orbit/app/plugins/ops/com/bb_docs/hermitix/orbit/ops/OpsPipelineHandler.java"
with io.open(ph, encoding="utf-8") as f:
    text = f.read()
pairs = [
  ("name, pipelineSpec(body), pipelineStatus(),\n                    UUID",
   "name, OpsSupport.writeResourceJson(pipelineSpec(body)),\n                    OpsSupport.writeResourceJson(pipelineStatus()),\n                    UUID"),
  ("                name, pipelineSpec(body), pipelineStatus(), now, id));",
   "                name, OpsSupport.writeResourceJson(pipelineSpec(body)),\n                OpsSupport.writeResourceJson(pipelineStatus()), now, id));"),
]
for old, new in pairs:
    if old in text:
        text = text.replace(old, new, 1)
        print("OK: " + old[:50].replace("\n", "|"))
    else:
        print("MISS: " + old[:50].replace("\n", "|"))
with io.open(ph, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("done")
