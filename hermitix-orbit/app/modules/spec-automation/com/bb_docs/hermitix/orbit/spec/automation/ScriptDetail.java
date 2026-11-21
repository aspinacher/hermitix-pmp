package com.bb_docs.hermitix.orbit.spec.automation;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 自动化脚本详情（`GET .../scripts/{id}`，需 `spec-automation:view`）。 */
public class ScriptDetail implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-automation.scriptDetail.select"),
                Arrays.asList(id, projectId, workType));
        if (row == null) {
            return ctx.error(1004, "记录不存在");
        }
        row.put("tags", ScriptSupport.tagsToList(row.get("tags")));
        return ctx.ok(row);
    }
}
