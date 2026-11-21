package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **测试目的的「库」**（S-228，2026-11-12）：平台级测试目的清单，项目从库里**复制**成项目行。
 *
 * <p>与 {@link PerfTestPurposeHandler}（项目字典）共用同一张表与同一套 SQL——库行就是
 * {@code project_id = 0} 的哨兵行（照全局资源池 project_id=0 的先例），**零新增 SQL**（一处定义：
 * 现有语句全部按 project_id 参数化，库行传 0 即得）。</p>
 *
 * <p>路由（平台级，{@code /api/v1/global-test-purposes}）：{@code GET} 清单（顺带**幂等种子**，
 * 判据同 S-203：含软删计数）、{@code POST} 新建、{@code PUT /{id}} 改、{@code DELETE /{id}} 软删。
 * 权限照全局资源池的先例：读用 {@code scenario:view}（选库要读，项目角色也可见）；
 * 写用 {@code purpose:manage:platform}（平台级，由清单声明把门，handler 内不再自查）。</p>
 *
 * <p><b>为什么「从库选」是复制不是引用</b>：库行不带项目归属，直接 union 进项目读路径会破坏
 * 「字典是每项目一套」的约定（PerfTestPurposeHandlerTests 钉着），且改库名会连带改所有项目——
 * 复制成项目行后，项目自己改自己的，库与项目互不牵连。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
public class PerfTestPurposeLibraryHandler implements ApiHandler {

    /** 库行在 perf_test_purpose 里的哨兵：project_id=0（照 PoolHandler 全局池的先例）。 */
    static final long LIBRARY_PROJECT_ID = 0L;

    private static final String KEY = "spec-performance.testPurpose.";

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("POST".equals(method)) {
            return create(ctx);
        }
        if ("PUT".equals(method)) {
            return update(ctx);
        }
        if ("DELETE".equals(method)) {
            return remove(ctx);
        }
        return list(ctx);
    }

    private Object list(ScriptContext ctx) {
        // 幂等种子：库**从未有过**任何行（含软删）才种默认清单；库被删光过也不再补（S-203 同判据）。
        if (countEver(ctx) == 0) {
            seed(ctx);
        }
        return ctx.ok(ctx.db.list(ctx.sql(KEY + "list"), Arrays.asList(LIBRARY_PROJECT_ID)));
    }

    private Object create(ScriptContext ctx) {
        String name = name(ctx);
        if (name == null) {
            return ctx.error(1001, "测试目的名称不能为空");
        }
        if (ctx.db.one(ctx.sql(KEY + "idByName"),
                Arrays.asList(LIBRARY_PROJECT_ID, name)) != null) {
            return ctx.error(1005, "库中已存在同名测试目的");
        }
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql(KEY + "insert"),
                Arrays.asList(LIBRARY_PROJECT_ID, name, description(ctx.request.body()),
                        nextOrder(ctx), null, now, now));
        return ctx.ok(Map.of("id", id));
    }

    private Object update(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql(KEY + "idExists"),
                Arrays.asList(id, LIBRARY_PROJECT_ID)) == null) {
            return ctx.error(1004, "库中不存在该测试目的");
        }
        String name = name(ctx);
        if (name == null) {
            return ctx.error(1001, "测试目的名称不能为空");
        }
        if (ctx.db.one(ctx.sql(KEY + "idByNameExcl"),
                Arrays.asList(LIBRARY_PROJECT_ID, name, id)) != null) {
            return ctx.error(1005, "库中已存在同名测试目的");
        }
        ctx.db.execute(ctx.sql(KEY + "update"),
                Arrays.asList(name, description(ctx.request.body()), ctx.now(), id));
        return ctx.ok(Map.of("id", id));
    }

    private Object remove(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql(KEY + "byId"),
                Arrays.asList(id, LIBRARY_PROJECT_ID));
        if (row == null) {
            return ctx.error(1004, "库中不存在该测试目的");
        }
        // **内置保护**（照 perf_engine / artifact_category 的 builtin 语义，退化用 Java 常量判）：
        // 内置 = 出厂种子清单（perf.strategy.defaults，配置即真相）。库的种子**不复活**（S-203），
        // 若无此保护，管理员把内置六项删光 = 库**永久为空**——所以内置行可改不可删。
        if (isBuiltin(ctx, String.valueOf(row.get("name")))) {
            return ctx.error(1005, "内置测试目的不可删（可改名 / 改描述）；要调整出厂清单请改配置 perf.strategy.defaults");
        }
        ctx.db.execute(ctx.sql(KEY + "softDelete"), Arrays.asList(ctx.now(), id));
        return ctx.ok(Map.of("deleted", true));
    }

    private boolean isBuiltin(ScriptContext ctx, String name) {
        String raw = PerfSupport.configText(ctx, PerfSupport.STRATEGY_DEFAULTS_KEY,
                PerfSupport.DEFAULT_STRATEGIES);
        for (String item : raw.split(",")) {
            if (item.trim().equals(name)) {
                return true;
            }
        }
        return false;
    }

    /** 种默认清单：值来自 {@code perf.strategy.defaults}，与项目字典的种子同一配置键（一处定义）。 */
    private void seed(ScriptContext ctx) {
        String raw = PerfSupport.configText(ctx, PerfSupport.STRATEGY_DEFAULTS_KEY,
                PerfSupport.DEFAULT_STRATEGIES);
        int order = 0;
        String now = ctx.now();
        for (String item : raw.split(",")) {
            String name = item.trim();
            if (name.isEmpty()) {
                continue;
            }
            ctx.db.insert(ctx.sql(KEY + "insert"),
                    Arrays.asList(LIBRARY_PROJECT_ID, name, null, order++, null, now, now));
        }
    }

    private int nextOrder(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(ctx.sql(KEY + "maxOrder"),
                Arrays.asList(LIBRARY_PROJECT_ID));
        return row == null ? 0 : ((Number) row.get("m")).intValue() + 1;
    }

    private int countEver(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(ctx.sql(KEY + "countEver"),
                Arrays.asList(LIBRARY_PROJECT_ID));
        return row == null ? 0 : ((Number) row.get("c")).intValue();
    }

    /** 取 name 并去空白；空返回 null（调用方回 1001）。 */
    private String name(ScriptContext ctx) {
        String name = PerfSupport.text(ctx.request.body().get("name"), null);
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        return name.trim();
    }

    private String description(Map<String, Object> body) {
        return PerfSupport.text(body.get("description"), null);
    }
}
