package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * **复制场景**（`POST .../scenarios/{id}/duplicate`，需 `scenario:manage`）——S-102。
 *
 * <p>把源场景的**配置整体**拷成一个新场景：脚本（**当前生效版本**）+ 线程组 / 压力配置 / 高级配置 /
 * 执行引擎 / 变量 / 域名绑定 / 环境变量 / 结果输出 / 资源池引用 / 日志级别。名称加「副本」、
 * 重名自动加序号。</p>
 *
 * <p><b>不拷什么</b>：参数化 / JAR **文件本体**（需在新场景重传——文件是二进制、按 file_id 关联，
 * 拷贝涉及存储复制，v1 不做）、执行历史 / 报告。**JMX 脚本本身会拷**（就是「当前生效版本」那一段）。</p>
 */
public class ScenarioDuplicate implements ApiHandler {

    /** 逐个「插新行 = 选源行」的配置表（每条的参数都是 `(新 scenario_id, 源 scenario_id)`）。 */
    private static final List<String> COPY_KEYS = List.of(
            "spec-performance.duplicate.advanced",
            "spec-performance.duplicate.log",
            "spec-performance.duplicate.threadGroup",
            "spec-performance.duplicate.groupPressure",
            "spec-performance.duplicate.groupPressureExt",
            "spec-performance.duplicate.engine",
            "spec-performance.duplicate.env",
            "spec-performance.duplicate.domain",
            "spec-performance.duplicate.variable",
            "spec-performance.duplicate.runExt",
            "spec-performance.duplicate.resultSink",
            "spec-performance.duplicate.poolRef");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long srcId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(srcId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }
        Map<String, Object> src = ctx.db.one(ctx.sql("spec-performance.scenario.get"), Arrays.asList(srcId));

        // 新名称：「原名 副本」（重名自动加序号——场景名无唯一约束，仍主动避免撞名）
        String baseName = (src.get("name") == null ? "场景" : src.get("name").toString()) + " 副本";
        String name = baseName;
        int n = 2;
        while (existsName(ctx, projectId, workType, name)) {
            name = baseName + " " + (n++);
        }

        String now = ctx.now();
        Object user = ctx.user == null ? null : ctx.user.get("username");
        long newId = ctx.db.insert(ctx.sql("spec-performance.scenario.insert"),
                Arrays.asList(projectId, workType, name, src.get("description"),
                        src.get("engine"), null, user, now, now));

        // 配置表整体拷贝
        for (String key : COPY_KEYS) {
            ctx.db.execute(ctx.sql(key), Arrays.asList(newId, srcId));
        }

        // 当前生效脚本 → 新场景 v1
        String xml = JmxSource.read(ctx, srcId, projectId, workType);
        if (xml != null) {
            Map<String, Object> picked = ScriptDraft.current(ctx, srcId, projectId, workType);
            String filename = picked == null || picked.get("filename") == null
                    ? "scenario.jmx" : picked.get("filename").toString();
            PerfSupport.saveScriptVersion(ctx, newId, filename, xml, "复制自场景 #" + srcId);
        }
        return ctx.ok(Map.of("id", newId));
    }

    private static boolean existsName(ScriptContext ctx, long projectId, String workType, String name) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.duplicate.nameExists"),
                Arrays.asList(projectId, workType, name));
        return row != null && ((Number) row.get("c")).intValue() > 0;
    }
}
