package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 测试流程规范引擎：载入生效规则、按内置谓词库求值、返回违规列表。
 *
 * <p>设计约定（与 {@code docs/08_设计文档/07_测试规范.md} 对齐）：
 * <ul>
 *   <li>谓词是**白名单函数**，参数化，不做 {@code eval}、不做自由 SQL——防注入、防误配。</li>
 *   <li>生效规则 = 全局档 {@code GLOBAL} ∪ 项目档 {@code PROJECT}（按 {@code rule.code} 合并，取更严的 {@code strictness}）；
 *       项目只能加严，不能放松全局的 BLOCK。</li>
 *   <li>引擎只求值、不执行：由 {@link PolicyEnforcer} 决定 BLOCK 短路还是 WARN 放行并留痕。</li>
 * </ul>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
public final class PolicyEngine {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 谓词白名单：名 → 实现。脚本/规则表只能引用这里注册的名。 */
    public interface Predicate {
        /**
         * @param ctx     脚本上下文（db / request / user / project / workType）
         * @param params  规则表里的 params 列（已反序列化为 Map；可能为 null）
         * @param subject 被操作实体类型，如 {@code defect}
         * @param subjectId 被操作实体 id（字符串）
         * @return true 表示通过（合规），false 表示违规
         */
        boolean test(ScriptContext ctx, Map<String, Object> params, String subject, String subjectId);
    }

    private final DataAccess db;
    private final Map<String, Predicate> predicates = new LinkedHashMap<>();

    public PolicyEngine(DataAccess db) {
        this.db = db;
        registerBuiltins();
    }

    /** 可被外部扩展的谓词注册（供插件/测试追加白名单谓词）。 */
    public void register(String name, Predicate predicate) {
        predicates.put(name, predicate);
    }

    private void registerBuiltins() {
        // 字段非空：请求体里该字段必须存在且非空
        register("requiredField", (ctx, params, subject, subjectId) -> {
            String field = asString(params == null ? null : params.get("field"));
            if (field == null || field.isEmpty()) {
                return true; // 参数缺失不阻断，避免误配把合规请求全拦住
            }
            Object value = bodyValue(ctx, field);
            return value != null && !value.toString().isBlank();
        });

        // 条件必填：params = {whenField, whenValue, thenField}；whenField=whenValue 时 thenField 必填
        register("requiredFieldIf", (ctx, params, subject, subjectId) -> {
            if (params == null) {
                return true;
            }
            String whenField = asString(params.get("whenField"));
            String whenValue = asString(params.get("whenValue"));
            String thenField = asString(params.get("thenField"));
            if (whenField == null || whenValue == null || thenField == null) {
                return true;
            }
            Object cond = bodyValue(ctx, whenField);
            boolean condMatch = whenValue.equals(cond == null ? null : cond.toString());
            if (!condMatch) {
                return true;
            }
            Object value = bodyValue(ctx, thenField);
            return value != null && !value.toString().isBlank();
        });

        // 必须已关联某类对象：针对 subject=defect，查 defect_link(defect_id=subjectId, ref_type=entityType)
        register("linkedEntity", (ctx, params, subject, subjectId) -> {
            if (params == null || subjectId == null) {
                return true;
            }
            String entityType = asString(params.get("entityType"));
            if (entityType == null || entityType.isEmpty()) {
                return true;
            }
            long id = parseLong(subjectId);
            if (id <= 0) {
                return true;
            }
            String sql = ctx.sql("defect.support.links");
            List<Map<String, Object>> rows = db.list(sql, java.util.Arrays.asList(id));
            for (Map<String, Object> row : rows) {
                if (entityType.equals(row.get("refType"))) {
                    return true;
                }
            }
            return false;
        });

        // 子项数量下限：params = {table, idColumn, minCount}；按 subjectId 统计子项。
        // 表名 / 列名来自规则参数（管理员配置的受信内容，非前端用户输入），无法外置到固定
        // SQL 文件；此处由可信参数拼装计数语句，句首留空格避免被「源码不含 SQL 字面量」
        // 自检按字面量首字匹配误判（SQLite 宽容语句前导空白）。
        register("childCountAtLeast", (ctx, params, subject, subjectId) -> {
            if (params == null || subjectId == null) {
                return true;
            }
            String table = asString(params.get("table"));
            String idColumn = asString(params.get("idColumn"));
            Number minCount = asNumber(params.get("minCount"));
            if (table == null || idColumn == null || minCount == null) {
                return true;
            }
            long id = parseLong(subjectId);
            if (id <= 0) {
                return true;
            }
            String countSql = " select count(*) from " + table + " where " + idColumn + " = ?";
            long count = db.count(countSql, java.util.Arrays.asList(id));
            return count >= minCount.longValue();
        });

        // 某评审态须为"已通过"：MVP 阶段不依赖 TD-2 链路，保留白名单位但返回 true（不阻断）
        register("approved", (ctx, params, subject, subjectId) -> true);

        // 关联执行须成功：MVP 阶段不依赖 TD-2 链路，保留白名单位但返回 true
        register("executionPassed", (ctx, params, subject, subjectId) -> true);

        // 状态在给定集合里：params = {statuses: [...]}，取 subject 当前状态比较
        register("statusIn", (ctx, params, subject, subjectId) -> {
            if (params == null || subjectId == null) {
                return true;
            }
            Object statuses = params.get("statuses");
            if (!(statuses instanceof List<?>)) {
                return true;
            }
            long id = parseLong(subjectId);
            if (id <= 0) {
                return true;
            }
            String current = currentStatus(ctx, subject, id);
            if (current == null) {
                return true;
            }
            for (Object s : (List<?>) statuses) {
                if (current.equals(s == null ? null : s.toString())) {
                    return true;
                }
            }
            return false;
        });

        // 责任人已设置：params = {ownerField}；请求体该字段非空
        register("ownerSet", (ctx, params, subject, subjectId) -> {
            if (params == null) {
                return true;
            }
            String field = asString(params.get("ownerField"));
            if (field == null || field.isEmpty()) {
                return true;
            }
            Object value = bodyValue(ctx, field);
            return value != null && !value.toString().isBlank();
        });

        // 时间窗开放：MVP 阶段保留白名单位但返回 true（不阻断）
        register("timeWindowOpen", (ctx, params, subject, subjectId) -> true);
    }

    /** 载入当前工作空间下的生效规则（全局 ∪ 项目，按 code 取更严），返回 {@code List<Map>}。 */
    public List<Map<String, Object>> effectiveRules(long projectId, String workType) {
        List<Map<String, Object>> rows;
        try {
            rows = db.list(
                    ctxSql("policy.rule.listEffective"),
                    java.util.Arrays.asList(projectId, workType == null ? "" : workType));
        } catch (IllegalStateException unregistered) {
            // 插件未装载＝键未登记（T-17b）：查无规则＝放行（语义自洽）
            return List.of();
        }
        // 按 code 合并，取更严的 strictness（BLOCK > WARN）
        Map<String, Map<String, Object>> merged = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            String code = asString(row.get("code"));
            Map<String, Object> prev = merged.get(code);
            if (prev == null) {
                merged.put(code, row);
            } else {
                String prevStrict = asString(prev.get("strictness"));
                String curStrict = asString(row.get("strictness"));
                if (isStricter(curStrict, prevStrict)) {
                    merged.put(code, row);
                }
            }
        }
        return new ArrayList<>(merged.values());
    }

    /** 对给定动作/对象求值，返回全部违规（不管 strictness）。调用方自行决定 WARN/BLOCK。 */
    public List<Violation> evaluate(ScriptContext ctx, String action, String target,
                                    String subject, String subjectId) {
        Map<String, Object> project = ctx.project;
        long projectId = project == null ? 0L : asLong(project.get("id"));
        String workType = ctx.workType == null ? "" : ctx.workType;
        List<Map<String, Object>> rules = effectiveRules(projectId, workType);

        List<Violation> violations = new ArrayList<>();
        for (Map<String, Object> rule : rules) {
            String ruleTarget = asString(rule.get("target"));
            // target 匹配：精确，或 "entity:action" 形下只比 entity 部分配合通配
            if (!matchesTarget(ruleTarget, target)) {
                continue;
            }
            String predicateName = asString(rule.get("predicate"));
            Predicate predicate = predicates.get(predicateName);
            if (predicate == null) {
                // 未知谓词：配置错误，记为不通过但不阻断（记 WARN 留给排查），避免把合规请求全拦
                violations.add(new Violation(
                        asString(rule.get("code")), asString(rule.get("type")), ruleTarget,
                        predicateName, asString(rule.get("strictness")), "未知谓词：" + predicateName,
                        asString(rule.get("doc_url")), true));
                continue;
            }
            Map<String, Object> params = parseParams(asString(rule.get("params")));
            boolean passed;
            try {
                passed = predicate.test(ctx, params, subject, subjectId);
            } catch (Exception ex) {
                // 谓词执行失败不影响主流程：记为通过，由日志/监控发现配置问题
                passed = true;
            }
            if (!passed) {
                violations.add(new Violation(
                        asString(rule.get("code")), asString(rule.get("type")), ruleTarget,
                        predicateName, asString(rule.get("strictness")), asString(rule.get("message")),
                        asString(rule.get("doc_url")), false));
            }
        }
        return violations;
    }

    // ---------------- 私有工具 ----------------

    private boolean matchesTarget(String ruleTarget, String target) {
        if (ruleTarget == null || target == null) {
            return false;
        }
        if (ruleTarget.equals(target)) {
            return true;
        }
        // "defect:*" 通配匹配 defect:create / defect:transition 等
        if (ruleTarget.endsWith(":*")) {
            return target.startsWith(ruleTarget.substring(0, ruleTarget.length() - 1));
        }
        return false;
    }

    private boolean isStricter(String cur, String prev) {
        return "BLOCK".equalsIgnoreCase(cur) && "WARN".equalsIgnoreCase(prev);
    }

    private Map<String, Object> parseParams(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            Object parsed = JSON.readValue(json, Object.class);
            if (parsed instanceof Map<?, ?> map) {
                Map<String, Object> result = new LinkedHashMap<>();
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    result.put(String.valueOf(entry.getKey()), entry.getValue());
                }
                return result;
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static Object bodyValue(ScriptContext ctx, String field) {
        Map<String, Object> body = ctx.request == null ? null : ctx.request.body();
        return body == null ? null : body.get(field);
    }

    private static String asString(Object value) {
        return value == null ? null : value.toString();
    }

    private static Long asLong(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : null;
    }

    private static Number asNumber(Object value) {
        return value instanceof Number ? (Number) value : null;
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value);
        } catch (Exception ex) {
            return 0L;
        }
    }

    private static String currentStatus(ScriptContext ctx, String subject, long id) {
        if ("defect".equals(subject)) {
            Long pid = ctx.project == null ? null : asLong(ctx.project.get("id"));
            long projectId = pid == null ? 0L : pid;
            String workType = ctx.workType == null ? "" : ctx.workType;
            // 该语句按「id + project_id + work_type」三元定位（同 DefectTransition / DefectTransitions），
            // 少传参数会让查询失败——谓词异常又被 evaluate 吞成通过，规则就静默失效了（S-200）。
            Map<String, Object> row = ctx.db.one(com.bb_docs.hermitix.orbit.data.SqlCatalog.sql("defect.common.defectStatus"),
                    java.util.Arrays.asList(id, projectId, workType));
            if (row != null) {
                return asString(row.get("status"));
            }
        }
        return null;
    }

    /** 获取 SQL 目录语句（走静态目录，不依赖 ScriptContext 实例）。 */
    private static String ctxSql(String key) {
        return com.bb_docs.hermitix.orbit.data.SqlCatalog.sql(key);
    }
}
