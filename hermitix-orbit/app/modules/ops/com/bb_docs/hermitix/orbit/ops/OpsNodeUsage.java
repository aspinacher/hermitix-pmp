package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 「谁在用这台设备」的**在用反查**（S-234 P6 设备侧，照 {@code OpsPoolUsage} 的范式）：
 * 池成员关系（{@code ops_pool_node}，本域）+ 挡板实例的部署目标（{@code mock_instance.node_id}，跨域）。
 *
 * <p>**保护面就这两处，是有意收窄的**：perf 侧对设备**没有持久引用**——
 * {@code perf_execution.node_id} 是执行期快照，schema 注释明写「节点本身可能后被删」，
 * 历史记录有意允许悬空（自证「谁跑的」）；拿它拦删除会把历史记录变成「设备永远删不掉的锁」。
 * {@code perf_plan_group.monitor_node_id} 指监控拓扑（另一 id 空间），也不在此列。</p>
 *
 * <p>**容错**：挡板域的查询走**属主域声明的 key**（{@code mock.instance.usagesByNode}）——
 * mock 插件被停用时 key 不在目录里，此时查不到就**跳过**（不抛），
 * 与「点用点检」的容错口径一致（同 {@code OpsPoolUsage}）。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
public final class OpsNodeUsage {

    private OpsNodeUsage() {
    }

    /** 返回在用明细：`kind`（POOL_MEMBER / MOCK_INSTANCE）+ `name`；空 = 无引用。 */
    public static List<Map<String, Object>> usages(ScriptContext ctx, long nodeId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : ctx.db.list(ctx.sql("node.usage.byPool"), Arrays.asList(nodeId))) {
            out.add(Map.of("kind", "POOL_MEMBER", "name", String.valueOf(row.get("name"))));
        }
        try {
            for (Map<String, Object> row : ctx.db.list(ctx.sql("mock.instance.usagesByNode"),
                    Arrays.asList(nodeId))) {
                out.add(Map.of("kind", "MOCK_INSTANCE", "name", String.valueOf(row.get("name"))));
            }
        } catch (RuntimeException absent) {
            // mock 插件不在（key 未登记）：该域查不到就跳过——见类注释的容错口径
        }
        return out;
    }

    /** 按类汇总成一句人话（拒绝消息用）：如「池成员 2 个、挡板实例 1 个」。 */
    public static String summary(List<Map<String, Object>> usages) {
        long pools = usages.stream().filter(u -> "POOL_MEMBER".equals(u.get("kind"))).count();
        long instances = usages.stream().filter(u -> "MOCK_INSTANCE".equals(u.get("kind"))).count();
        StringBuilder sb = new StringBuilder();
        if (pools > 0) {
            sb.append("池成员 ").append(pools).append(" 处");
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
