# -*- coding: utf-8 -*-
import io

def sub_file(path, pairs):
    with io.open(path, encoding="utf-8") as f:
        text = f.read()
    for old, new in pairs:
        if old not in text:
            print("MISS: " + old[:60].replace("\n", "|"))
            continue
        text = text.replace(old, new, 1)
        print("OK: " + old[:40].replace("\n", "|"))
    with io.open(path, "w", encoding="utf-8", newline="") as f:
        f.write(text)

# ① OpsPipelineHandler：Map.of 不容忍 null → LinkedHashMap 组装（insert / update / run 三处）
ph = "hermitix-orbit/app/plugins/ops/com/bb_docs/hermitix/orbit/ops/OpsPipelineHandler.java"
sub_file(ph, [
  # insert spec
  ("""                    name, OpsSupport.writeResourceJson(Map.of(
                            "description", OpsSupport.text(body.get("description")),
                            "steps", OpsSupport.json(body.get("steps")),
                            "inputs", OpsSupport.json(body.get("inputs")))),
                    OpsSupport.writeResourceJson(Map.of("phase", "Active")),""",
   """                    name, pipelineSpec(body)), pipelineStatus(),"""),
  # update spec
  ("""                name, OpsSupport.writeResourceJson(Map.of(
                        "description", OpsSupport.text(body.get("description")),
                        "steps", OpsSupport.json(body.get("steps")),
                        "inputs", OpsSupport.json(body.get("inputs")))),
                OpsSupport.writeResourceJson(Map.of("phase", "Active")), now, id));""",
   """                name, pipelineSpec(body)), pipelineStatus(), now, id));"""),
  # run labels/spec/status
  ("""                runName,
                OpsSupport.writeResourceJson(Map.of("pipeline", OpsSupport.text(pipeline.get("name")))),
                OpsSupport.writeResourceJson(Map.of(
                        "pipelineId", pipelineId,
                        "pipelineName", OpsSupport.text(pipeline.get("name")))),
                OpsSupport.writeResourceJson(Map.of(
                        "phase", "RUNNING", "results", "[]", "passed", 0, "failed", 0,
                        "triggerBy", OpsSupport.operator(ctx), "startTime", now)),""",
   """                runName,
                OpsSupport.writeResourceJson(nullSafe("pipeline", OpsSupport.text(pipeline.get("name")))),
                OpsSupport.writeResourceJson(nullSafe(
                        "pipelineId", pipelineId,
                        "pipelineName", OpsSupport.text(pipeline.get("name")))),
                OpsSupport.writeResourceJson(nullSafe(
                        "phase", "RUNNING", "results", "[]", "passed", 0, "failed", 0,
                        "triggerBy", OpsSupport.operator(ctx), "startTime", now))),"""),
])

# ② Run 测试夹具顺序：executor V1 → ops V1 → ops V2
rt = "hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsRunHandlerTests.java"
sub_file(rt, [
  ("""                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));""",
   """                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));"""),
])
print("done")
