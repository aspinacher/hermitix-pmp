package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/** 删除场景文件（`DELETE .../files/{fileId}`，需 `scenario:manage`）——库里删行、磁盘删文件。 */
public class FileDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long fileId = ctx.pathId("fileId");

        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.scenarioFile.idPath"),
                Arrays.asList(fileId, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "文件不存在");
        }

        ctx.db.execute(ctx.sql("spec-performance.scenarioFile.delete"), Arrays.asList(fileId));
        ctx.files.delete((String) row.get("storedPath"));
        return ctx.ok(Map.of("deleted", true));
    }
}
