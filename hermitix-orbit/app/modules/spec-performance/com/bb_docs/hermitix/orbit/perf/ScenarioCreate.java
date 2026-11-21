package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** 新建场景（`POST .../scenarios`，需 `scenario:manage`）。 */
public class ScenarioCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString();
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "名称不能为空");
        }

        // S-149：脚本名**项目 × 类型内唯一**（软删行已改名，不占名）
        if (ctx.db.one(ctx.sql("spec-performance.scenario.idByName"),
                Arrays.asList(projectId, workType, name.trim())) != null) {
            return ctx.error(1005, "同名脚本已存在");
        }

        // **引擎**（S-234 P4）：给了 code 就必须是真引擎；**空 = 不指定**（不再写死 "jmeter"）。
        //
        // **为什么去掉写死的兜底**：写死兜底等于「填错也看不出」——用户没选引擎，
        // 库里却躺着一个 jmeter，执行时按 JMeter 跑；而且它让「引擎 ↔ 场景」这条引用
        // **看着像有值、实则没有**（与场景那层的校验口径也不一致）。
        String engine = PerfSupport.normalizeEngine(body.get("engine"));
        if (engine != null && !PerfSupport.engineExists(ctx, engine)) {
            return ctx.error(1001, "引擎不存在：" + engine + "（先到「压测引擎」里添加该引擎）");
        }

        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(projectId);
        params.add(workType);
        params.add(name.trim());
        params.add(body.get("description"));
        params.add(engine);
        params.add(body.get("scriptPath"));
        params.add(ctx.user == null ? null : ctx.user.get("username"));
        params.add(now);
        params.add(now);
        long id = ctx.db.insert(
                ctx.sql("spec-performance.scenario.insert"),
                params);
        return ctx.ok(Map.of("id", id));
    }
}
