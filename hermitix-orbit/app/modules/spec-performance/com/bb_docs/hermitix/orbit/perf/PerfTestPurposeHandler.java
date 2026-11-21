package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **项目的测试目的字典**（S-100，2026-10-27）。
 *
 * <p>场景里那一维（基准 / 负载 / 容量 / 稳定性 / 浪涌 / 集合点…）原先叫「工作类型」，与**平台级
 * 「工作类型」**（项目 × 类型的 8 类型维度）同名不同义——现改叫**测试目的**，并把它从「平台级
 * {@code sys_config} 候选项」升成**项目维度的字典**：每个项目有自己的一套，增删改入口在**性能场景页**。</p>
 *
 * <p>路由（均在 {@code /api/v1/projects/{projectSlug}/{workType}} 之下）：
 * {@code GET} 列表（顺带**幂等种子**）、{@code POST} 新建、{@code PUT /{id}} 改、{@code DELETE /{id}} 软删。
 * 读写复用 {@code scenario:view} / {@code scenario:manage}——本字典是场景页的一部分，不新增权限点。</p>
 *
 * <p><b>为什么种子放在这里种</b>（沿 project-board {@code PhaseList} 的先例）：内核没有「项目已创建」
 * 事件、插件也不该反向改内核，故**首次打开性能场景页时**若本项目字典为空就种默认清单——效果等同
 * 「新建项目即生成」，且不动内核。种子的默认值来自 {@code sys_config} 的 {@code perf.strategy.defaults}；
 * 待 S-68 的「测试方案」落地后，改从方案里的测试目的段取（无方案仍回落默认）。</p>
 */
public class PerfTestPurposeHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("POST".equals(method)) {
            // 从库复制（S-228）：/test-purposes/import 与「新建」同为 POST，按路径分派。
            if (ctx.request.path != null && ctx.request.path.endsWith("/import")) {
                return importFromLibrary(ctx, projectId);
            }
            return create(ctx, projectId);
        }
        if ("PUT".equals(method)) {
            return update(ctx, projectId);
        }
        if ("DELETE".equals(method)) {
            return remove(ctx, projectId);
        }
        return list(ctx, projectId);
    }

    private Object list(ScriptContext ctx, long projectId) {
        // 幂等种子：本项目**从未有过**任何行（含软删）才种默认清单；项目自己删光过也不再补（可能是刻意自定义）。
        // 判据必须**含软删**——只数在册行的话，用户把字典删光后下次打开又会被自动补回来（S-203）。
        if (countEver(ctx, projectId) == 0) {
            seed(ctx, projectId);
        }
        return ctx.ok(ctx.db.list(ctx.sql("spec-performance.testPurpose.list"),
                Arrays.asList(projectId)));
    }

    private Object create(ScriptContext ctx, long projectId) {
        Map<String, Object> body = ctx.request.body();
        String name = PerfSupport.text(body.get("name"), null);
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "测试目的名称不能为空");
        }
        name = name.trim();
        if (ctx.db.one(ctx.sql("spec-performance.testPurpose.idByName"),
                Arrays.asList(projectId, name)) != null) {
            return ctx.error(1005, "同名测试目的已存在");
        }
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("spec-performance.testPurpose.insert"),
                Arrays.asList(projectId, name, PerfSupport.text(body.get("description"), null),
                        nextOrder(ctx, projectId), null, now, now));
        return ctx.ok(Map.of("id", id));
    }

    private Object update(ScriptContext ctx, long projectId) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("spec-performance.testPurpose.idExists"),
                Arrays.asList(id, projectId)) == null) {
            return ctx.error(1004, "测试目的不存在");
        }
        Map<String, Object> body = ctx.request.body();
        String name = PerfSupport.text(body.get("name"), null);
        if (name == null || name.trim().isEmpty()) {
            return ctx.error(1001, "测试目的名称不能为空");
        }
        name = name.trim();
        if (ctx.db.one(ctx.sql("spec-performance.testPurpose.idByNameExcl"),
                Arrays.asList(projectId, name, id)) != null) {
            return ctx.error(1005, "同名测试目的已存在");
        }
        ctx.db.execute(ctx.sql("spec-performance.testPurpose.update"),
                Arrays.asList(name, PerfSupport.text(body.get("description"), null), ctx.now(), id));
        return ctx.ok(Map.of("id", id));
    }

    private Object remove(ScriptContext ctx, long projectId) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("spec-performance.testPurpose.idExists"),
                Arrays.asList(id, projectId)) == null) {
            return ctx.error(1004, "测试目的不存在");
        }
        ctx.db.execute(ctx.sql("spec-performance.testPurpose.softDelete"),
                Arrays.asList(ctx.now(), id));
        return ctx.ok(Map.of("deleted", true));
    }

    /**
     * **从库复制**（S-228）：把选中的库行复制成项目行——复制不是引用：库行改名会连带改所有项目，
     * 且无项目归属的行进不了项目读路径。
     *
     * <p>幂等：项目里已有同名的**跳过**（重复导入不报错）；库行不存在（或已删）进 missing。
     * 返回 {@code {copied, skipped, missing}}，前端据此提示。</p>
     */
    private Object importFromLibrary(ScriptContext ctx, long projectId) {
        Object raw = ctx.request.body().get("ids");
        if (!(raw instanceof List<?> ids) || ids.isEmpty()) {
            return ctx.error(1001, "请选择要导入的测试目的（ids 不能为空）");
        }
        int copied = 0;
        int skipped = 0;
        List<Object> missing = new ArrayList<>();
        String now = ctx.now();
        for (Object item : ids) {
            if (!(item instanceof Number num)) {
                missing.add(item);
                continue;
            }
            long libId = num.longValue();
            Map<String, Object> lib = ctx.db.one(ctx.sql("spec-performance.testPurpose.byId"),
                    Arrays.asList(libId, PerfTestPurposeLibraryHandler.LIBRARY_PROJECT_ID));
            if (lib == null) {
                missing.add(libId);
                continue;
            }
            String name = String.valueOf(lib.get("name"));
            if (ctx.db.one(ctx.sql("spec-performance.testPurpose.idByName"),
                    Arrays.asList(projectId, name)) != null) {
                skipped++;
                continue;
            }
            Object desc = lib.get("description");
            ctx.db.insert(ctx.sql("spec-performance.testPurpose.insert"),
                    Arrays.asList(projectId, name, desc == null ? null : String.valueOf(desc),
                            nextOrder(ctx, projectId), libId, now, now));
            copied++;
        }
        return ctx.ok(Map.of("copied", copied, "skipped", skipped, "missing", missing));
    }

    /** 种默认清单：值来自 `perf.strategy.defaults`（逗号分隔），缺失回落内置默认。 */
    private void seed(ScriptContext ctx, long projectId) {
        String raw = PerfSupport.configText(ctx, PerfSupport.STRATEGY_DEFAULTS_KEY,
                PerfSupport.DEFAULT_STRATEGIES);
        int order = 0;
        String now = ctx.now();
        for (String item : raw.split(",")) {
            String name = item.trim();
            if (name.isEmpty()) {
                continue;
            }
            ctx.db.insert(ctx.sql("spec-performance.testPurpose.insert"),
                    Arrays.asList(projectId, name, null, order++, null, now, now));
        }
    }

    private int nextOrder(ScriptContext ctx, long projectId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.testPurpose.maxOrder"),
                Arrays.asList(projectId));
        return row == null ? 0 : ((Number) row.get("m")).intValue() + 1;
    }

    /** 本项目**含软删**的行数（幂等种子的判据：0 = 从未种过 / 建过）。 */
    private int countEver(ScriptContext ctx, long projectId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.testPurpose.countEver"),
                Arrays.asList(projectId));
        return row == null ? 0 : ((Number) row.get("c")).intValue();
    }
}
