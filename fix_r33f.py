# -*- coding: utf-8 -*-
import io

# OpsAgentHandlerTests / OpsClaimTests：夹具补 executor V1 + ops V2（Run 资源需要 ops_resource 表）
for path, marker in [
  ("hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsAgentHandlerTests.java", "ops-agent-test"),
  ("hermitix-orbit/app/backend/src/test/java/com/bb_docs/hermitix/orbit/ops/OpsClaimTests.java", "ops-claim-test"),
]:
    with io.open(path, encoding="utf-8") as f:
        text = f.read()
    old = '''        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V1__init.sql"), StandardCharsets.UTF_8));'''
    new = old + '''
        database.runScript(Files.readString(
                Path.of("app/plugins/executor/db/migration/V1__init.sql"), StandardCharsets.UTF_8));
        database.runScript(Files.readString(
                Path.of("app/plugins/ops/db/migration/V2__resource_model.sql"), StandardCharsets.UTF_8));'''
    if old in text:
        text = text.replace(old, new, 1)
        print("OK: " + path.split("/")[-1])
    else:
        print("MISS: " + path.split("/")[-1])
    with io.open(path, "w", encoding="utf-8", newline="") as f:
        f.write(text)
print("done")
