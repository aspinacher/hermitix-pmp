package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 「谁在用这个池」的**在用反查**（S-234 P6 池侧，照制品侧 {@code ArtifactUsage} 的范式）：
 * perf 场景绑定（`perf_scenario_pool_ref`）+ 挡板实例挂池（`mock_instance.pool_id`）。
 *
 * <p>**容错**：查询走**属主域声明的 key**（perf / mock）——对应插件被停用时 key 不在目录里，
 * 此时该域的「在用」查不到就**跳过**（不抛）：删池的引用保护退化为「已启用域能查到的部分」，
 * 与「点用点检」的容错口径一致。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
public final class OpsPoolUsage {

    private OpsPoolUsage() {
    }

    /** 返回在用明细：`kind`（PERF_SCENARIO / MOCK_INSTANCE）+ `name`；空 = 无引用。 */
    public static List<Map<String, Object>> usages(ScriptContext ctx, long poolId) {
        List<Map<String, Object>> out = new ArrayList<>();
        try {
            for (Map<String, Object> row : ctx.db.list(ctx.sql("spec-performance.poolRef.usagesByPool"),
                    Arrays.asList(poolId))) {
                out.add(Map.of("kind", "PERF_SCENARIO", "name", String.valueOf(row.get("name"))));
            }
        } catch (RuntimeException absent) {
            // perf 插件不在（key 未登记）：该域查不到就跳过——见类注释的容错口径
        }
        try {
            for (Map<String, Object> row : ctx.db.list(ctx.sql("mock.instance.usagesByPool"),
                    Arrays.asList(poolId))) {
                out.add(Map.of("kind", "MOCK_INSTANCE", "name", String.valueOf(row.get("name"))));
            }
        } catch (RuntimeException absent) {
            // mock 插件不在：同上
        }
        return out;
    }

    /** 按类汇总成一句人话（拒绝消息用）：如「场景绑定 2 个、挡板实例 1 个」。 */
    public static String summary(List<Map<String, Object>> usages) {
        long scenarios = usages.stream().filter(u -> "PERF_SCENARIO".equals(u.get("kind"))).count();
        long instances = usages.stream().filter(u -> "MOCK_INSTANCE".equals(u.get("kind"))).count();
        StringBuilder sb = new StringBuilder();
        if (scenarios > 0) {
            sb.append("场景绑定 ").append(scenarios).append(" 个");
        }
        if (instances > 0) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append("挡板实例 ").append(instances).append(" 个");
        }
        return sb.toString();
    }
}
