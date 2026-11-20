package com.bb_docs.hermitix.orbit.artifact;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **「这个制品有没有人在用」**（S-234 P0）——制品删除前的引用计数。
 *
 * <p><b>为什么要有它</b>：制品是**被引对象**，而引用方散在三个插件里——
 * 压测引擎安装包（{@code engine_pack.artifact_id}，S-306 起真源；旧 perf_engine_pack 为迁移期快照）、挡板实例
 * （{@code mock_instance.deploy_artifact_id}）、运维动作（{@code ops_action.artifact_id}，P1）。
 * 此前**一条删除保护都没有**：删了制品，引用它的挡板照样显示「制品 #N」像是完好的，
 * 真正部署时才报「该制品没有下载令牌」——<b>现象与原因隔着好几层</b>。</p>
 *
 * <p><b>为什么判据住在制品库这一侧</b>：同 S-233 的「判据是制品库的事，该由制品库自己说」——
 * 若让三个引用方各报各的，制品库要拼三份协议；由制品库统一去数，引用方只需保证
 * 「存进来的是真 id」。</p>
 *
 * <p><b>为什么读别的插件的表不违反插件解耦</b>：**只读不写**对方的状态
 * （见 {@code artifact.sql} 目录头注释的约定），且对方的插件可能没启用——
 * 故每条查询**独立容错**：取不到（表不存在）就当「没人引用」。</p>
 *
 * <p><b>⚠️ 「取不到」当「没人引用」是有意的取舍</b>：那个插件没启用 ⇒ 它的引用方数据
 * 也不存在（表都是它建的）⇒ 判「没人引用」是**对的**，不是漏判。
 * 真正的漏判风险是「表在、但查询语句本身写错」——那种情况会抛异常而不是返回 0，
 * 本类把异常吞成 0 就会掩盖它。故 {@link #countOf} **只吞「表/列不存在」这一类**，
 * 其它异常照抛（宁可 500 也不静默放行删除）。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
public final class ArtifactUsage {

    private ArtifactUsage() {
    }

    /**
     * 引用方清单：**代码**（给用户看）+ **计数 SQL 的 key** + **明细 SQL 的 key**。
     *
     * <p>顺序＝用户最可能关心的顺序（引擎包 → 挡板实例 → 动作）。</p>
     */
    // **运维动作**（S-309 R3-2 起 = ActionTemplate 资源）不走 SQL 计数：artifactId 在 spec JSON 内，
    // H2 无 JSON 函数不能 SQL 过滤——由 actionTemplateUsages 在 Java 侧比对（见 usages 尾部）。
    private static final List<String[]> SOURCES = List.of(
            new String[]{"压测引擎安装包", "artifact.usage.byEnginePack", "artifact.usage.enginePacks"},
            new String[]{"挡板实例", "artifact.usage.byMockInstance", "artifact.usage.mockInstances"});

    /**
     * 数一遍：这个制品被谁引用着。
     *
     * @param ctx 当前请求上下文
     * @param artifactId 制品 id
     * @return 引用方清单（**空的＝没人用**，可安全删除）
     */
    public static List<Map<String, Object>> usages(ScriptContext ctx, long artifactId) {
        List<Map<String, Object>> found = new ArrayList<>();
        for (String[] source : SOURCES) {
            long count = countOf(ctx, source[1], artifactId);
            if (count > 0) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("source", source[0]);
                item.put("count", count);
                // **明细**（S-234 P6）：把「是哪一个」也带出来——
                // 只说「有 3 个挡板实例在用」，用户还得自己去列表里一个个找。
                item.put("items", detailsOf(ctx, source[2], artifactId));
                found.add(item);
            }
        }
        // **运维动作**（ActionTemplate 资源）：artifactId 活在 spec JSON 里，Java 侧逐行比对。
        List<Map<String, Object>> actionItems = actionTemplateUsages(ctx, artifactId);
        if (!actionItems.isEmpty()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("source", "运维动作");
            item.put("count", actionItems.size());
            item.put("items", actionItems);
            found.add(item);
        }
        return found;
    }

    /**
     * 数 **ActionTemplate 资源**里 spec.artifactId 指向该制品的引用（跨插件只读 ops_resource，
     * 容错口径同前：表不存在 = ops 插件没启用 = 没有引用方）。
     */
    private static List<Map<String, Object>> actionTemplateUsages(ScriptContext ctx, long artifactId) {
        List<Map<String, Object>> items = new ArrayList<>();
        try {
            for (Map<String, Object> row : ctx.db.list(
                    ctx.sql("artifact.usage.actionTemplates"), List.of())) {
                Map<String, Object> spec = parseResourceSpec(row.get("spec"));
                if (spec.get("artifactId") instanceof Number n && n.longValue() == artifactId) {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", row.get("id"));
                    item.put("ref", row.get("name"));
                    item.put("label", String.valueOf(row.get("name")));
                    items.add(item);
                }
            }
        } catch (RuntimeException ex) {
            if (!isMissingTable(ex)) {
                throw ex;
            }
            // ops 插件未启用 / 表不存在 ⇒ 没有引用方
        }
        return items;
    }

    /** spec JSON（文本/byte[]/Map）→ Map；损坏按空 Map（无引用）。 */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseResourceSpec(Object json) {
        if (json instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        if (json instanceof byte[] bytes) {
            json = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        }
        if (json == null) {
            return Map.of();
        }
        try {
            return new ObjectMapper().readValue(json.toString(), Map.class);
        } catch (Exception e) {
            return Map.of();
        }
    }

    /**
     * 取回某个引用方的**明细行**（id + 名字）；**表或列不存在**时回空表。
     *
     * <p><b>为什么明细也要容错</b>：与计数同一条理由——那个插件可能没启用，
     * 表不存在 ⇒ 没有引用方 ⇒ 空表是对的。</p>
     */
    private static List<Map<String, Object>> detailsOf(ScriptContext ctx, String sqlKey, long artifactId) {
        List<Map<String, Object>> items = new ArrayList<>();
        try {
            for (Map<String, Object> row : ctx.db.list(ctx.sql(sqlKey), Arrays.asList(artifactId))) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", row.get("id"));
                item.put("ref", row.get("ref"));
                item.put("label", row.get("label"));
                items.add(item);
            }
        } catch (RuntimeException ex) {
            if (!isMissingTable(ex)) {
                throw ex;
            }
            // 表不存在 ⇒ 没有引用方
        }
        return items;
    }

    /**
     * 按某条计数 SQL 数引用数；**表或列不存在**时当 0。
     *
     * <p><b>为什么只吞这一类异常</b>：表不存在＝那个插件没启用＝它的引用方数据也不存在
     * ⇒ 判「没人引用」是对的；而语句写错会抛别的异常（SQL 语法错之类），
     * 吞掉就变成「静默放行删除」——那正是本项要防的失败模式。故只吞「表/列不存在」。</p>
     */
    private static long countOf(ScriptContext ctx, String sqlKey, long artifactId) {
        try {
            Map<String, Object> row = ctx.db.one(ctx.sql(sqlKey), Arrays.asList(artifactId));
            if (row == null) {
                return 0L;
            }
            Object value = row.get("c");
            return value instanceof Number number ? number.longValue() : 0L;
        } catch (RuntimeException ex) {
            if (isMissingTable(ex)) {
                return 0L;
            }
            throw ex;
        }
    }

    /**
     * 判断异常是不是「表 / 列不存在」。
     *
     * <p>SQLite / MySQL / H2 的措辞不同，故按关键词判（而不是按 SQLState）：
     * SQLite 报 {@code no such table: xxx} / {@code no such column: xxx}，
     * MySQL 报 {@code Table 'db.xxx' doesn't exist} / {@code Unknown column 'xxx' in 'field list'}，
     * <b>H2 报 {@code Table "xxx" not found} / {@code Column "xxx" not found}</b>（测试轨 MODE=MySQL，
     * 与生产 MySQL 同一条代码路径，缺的正是这句——见 .tmp/p2x-orbit-db/test-full3.log）。</p>
     */
    private static boolean isMissingTable(RuntimeException ex) {
        String message = ex.getMessage();
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        return lower.contains("no such table")
                || lower.contains("no such column")
                || lower.contains("doesn't exist")
                || lower.contains("unknown column")
                || lower.matches("(?s).*table \"[^\"]+\" not found.*")
                || lower.matches("(?s).*column \"[^\"]+\" not found.*");
    }
}
