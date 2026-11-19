package com.bb_docs.hermitix.orbit.testcase;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 更新用例（`PUT .../cases/{id}`，需 `case:manage`）。
 *
 * <p>语义是**整体替换**：提交什么就是什么。前端编辑表单因此先把详情灌进去再改单个字段，
 * 避免「只改了名称、其它字段被清空」。</p>
 */
public class CaseUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long id = ctx.pathId();

        if (ctx.db.one(ctx.sql("testcase.caseUpdate.exists"),
                Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "用例不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "用例名称不能为空");
        }

        List<Object> params = new ArrayList<>();
        params.add(body.get("name"));
        params.add(body.get("description"));
        params.add(body.get("module"));
        params.add(CaseSupport.joinTags(body.get("tags")));
        params.add(body.get("caseType"));
        params.add(ctx.now());
        params.add(id);
        ctx.db.execute(ctx.sql("testcase.caseUpdate.update"), params);

        // 版本号自增，回给前端以便后续并发判断
        Map<String, Object> row = ctx.db.one(ctx.sql("testcase.caseUpdate.versionById"), Arrays.asList(id));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("version", row == null ? null : row.get("version"));
        return ctx.ok(result);
    }
}
