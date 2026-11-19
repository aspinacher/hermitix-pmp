package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.ObjectMapper;

/**
 * **引擎组件·写入**（S-273-P1，33 册 §二：{@code PUT /api/v1/perf-engines/components}，需
 * {@code engine:manage:platform}）。
 *
 * <p>请求体：{@code { engineCode, components: [ { roleCode, roleName, isExecution, deployKind,
 * requires, packRefs, defaultsJson, capabilities, deleted?, engineCode? } ] }}。行内
 * {@code engineCode} 缺省取顶层——从引擎视图编辑「平台共享行」（{@code engine_code=''}）时
 * 按行内值落库，<b>归属不漂移</b>。</p>
 *
 * <p><b>写权限分层</b>（照 SurveyFieldSave 口径）：引擎自有组件走路由权限
 * {@code engine:manage:platform}；<b>平台共享组件</b>（{@code engine_code=''}，所有引擎共用）
 * 改写影响全部引擎 ⇒ 额外 {@code ctx.requireAdmin()}（403 拦截）。</p>
 *
 * <p><b>upsert 幂等</b>（33 册 §二）：按 (engine_code, role_code) 覆盖，无则 insert、有则 update
 * （软删行一并复活，is_deleted=0——角色码是组件的稳定键，重新声明即找回旧键）；
 * {@code deleted: true} 走软删（历史部署方案可能还引用着它，P2 再议清理）。</p>
 *
 * <p><b>关系护栏</b>（33 册 §六 P1「双向对账」）：{@code requires} 引用的角色码必须**对得上账**——
 * 本次请求保存的行 ∪ 库里该引擎可见行（引擎自有 ∪ 平台共享，刨掉本次软删行）。自引用一律拒绝。
 * 空悬边若放到 P2 拓扑排序才炸，症状与原因会隔着整层——在写入时就拦下。</p>
 *
 * <p><b>执行角色恰一个</b>（评审 finding #2，09 册 2026-11-13）：{@code is_execution} 是
 * 「测试单元默认挂哪个角色」的解析依据，合并视图里被标记的行**超过一个就拒绝**（1005，
 * 明确点名——不静默接受）；同一批里「把旧标记清掉 + 给新角色打标」是一条请求完成的，
 * 不必分两次。未标记任何行时回落默认 {@code agent}（评审落定）。</p>
 */
public class EngineComponentSave implements ApiHandler {

    /** 组件角色码的合法形态（与引擎 code 同风格：小写字母 / 数字 / 下划线 / 连字符）。 */
    private static final java.util.regex.Pattern ROLE_CODE_PATTERN =
            java.util.regex.Pattern.compile("\\A[a-z0-9][a-z0-9_-]{0,63}\\z");

    /** 部署形态（33 册 §二 三值）：目标机进程 / 容器 / 外部服务。 */
    private static final List<String> DEPLOY_KINDS = List.of("process", "container", "service");

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 一行组件的归一化形态（整批校验通过后才落库——半行状态不进库）。 */
    private record Row(String scope, String roleCode, String roleName, int isExecution, String deployKind,
                       String requires, String packRefs, String defaultsJson, String capabilities,
                       boolean deleted) {
    }

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String topScope = scopeOf(body.get("engineCode"));
        List<Map<String, Object>> rawRows = PerfSupport.rows(body.get("components"));
        if (rawRows.isEmpty()) {
            return ctx.error(1001, "请给出要保存的组件（components）");
        }

        // ---------- 第一遍：逐行归一化 + 字段校验（一行错整批不落库——部分成功会让界面与库对不上） ----------
        List<Row> rows = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Map<String, Object> raw : rawRows) {
            // **行级归属**：行内 engineCode 覆盖顶层（编辑平台共享行时归属不漂移）
            String scope = raw.get("engineCode") == null ? topScope : scopeOf(raw.get("engineCode"));
            boolean deleted = PerfSupport.truthy(raw.get("deleted"), false);
            String roleCode = PerfSupport.text(raw.get("roleCode"), null);
            roleCode = roleCode == null ? null : roleCode.trim().toLowerCase(Locale.ROOT);
            if (roleCode == null || !ROLE_CODE_PATTERN.matcher(roleCode).matches()) {
                return ctx.error(1001, "角色码只能是小写字母 / 数字 / 下划线 / 连字符（如 controller、agent）");
            }
            if (!seen.add(scope + "|" + roleCode)) {
                return ctx.error(1001, "同一批里出现了重复组件：" + scopeLabel(scope) + " / " + roleCode);
            }
            // **写权限分层**：平台共享行所有引擎共用 ⇒ 需平台管理员；引擎自有行校验引擎存在
            if (scope.isEmpty()) {
                ctx.requireAdmin();
            } else if (!PerfSupport.engineExists(ctx, scope)) {
                return ctx.error(1001, "引擎不存在：" + scope + "（先到「引擎清单」里添加该引擎）");
            }
            if (deleted) {
                rows.add(new Row(scope, roleCode, null, 0, null, null, null, null, null, true));
                continue;
            }
            String roleName = PerfSupport.text(raw.get("roleName"), null);
            if (roleName == null || roleName.isBlank()) {
                return ctx.error(1001, "角色显示名不能为空（" + scopeLabel(scope) + " / " + roleCode + "）");
            }
            String deployKind = PerfSupport.text(raw.get("deployKind"), "process");
            if (!DEPLOY_KINDS.contains(deployKind)) {
                return ctx.error(1001, "部署形态只能是 process / container / service（"
                        + scopeLabel(scope) + " / " + roleCode + "）");
            }
            // 依赖角色码：逗号串 / 数组都收（texts 去空去重保序），逐个校形态、拒自引用
            List<String> requires = normalizeRoleCodes(PerfSupport.texts(raw.get("requires")));
            if (requires == null) {
                return ctx.error(1001, "依赖角色码不合法（小写字母 / 数字 / 下划线 / 连字符，逗号分隔）："
                        + scopeLabel(scope) + " / " + roleCode);
            }
            if (requires.contains(roleCode)) {
                return ctx.error(1001, "组件不能依赖自己（" + scopeLabel(scope) + " / " + roleCode + "）");
            }
            String defaultsJson = PerfSupport.text(raw.get("defaultsJson"), null);
            if (defaultsJson != null) {
                defaultsJson = defaultsJson.trim();
                if (defaultsJson.isEmpty()) {
                    defaultsJson = null;
                } else if (!isJson(defaultsJson)) {
                    return ctx.error(1001, "默认参数不是合法 JSON（" + scopeLabel(scope) + " / " + roleCode + "）");
                }
            }
            rows.add(new Row(scope, roleCode, roleName,
                    PerfSupport.truthy(raw.get("isExecution"), false) ? 1 : 0,
                    deployKind,
                    String.join(",", requires),
                    String.join(",", PerfSupport.texts(raw.get("packRefs"))),
                    defaultsJson,
                    String.join(",", PerfSupport.texts(raw.get("capabilities"))),
                    false));
        }

        // ---------- 第二遍：requires 对账 + 执行角色恰一（都以「落库后的合并视图」为准） ----------
        List<Map<String, Object>> dbRows = ctx.db.list(ctx.sql("spec-performance.engineComponent.list"),
                Arrays.asList(topScope));
        Set<String> knownPairs = new LinkedHashSet<>();
        Map<String, Integer> executionAfter = new LinkedHashMap<>();
        for (Map<String, Object> r : dbRows) {
            String pair = String.valueOf(r.get("engineCode")) + "|" + String.valueOf(r.get("roleCode"));
            knownPairs.add(pair);
            Integer flagged = PerfSupport.asInt(r.get("isExecution"));
            executionAfter.put(pair, flagged == null ? 0 : flagged);
        }
        for (Row row : rows) {
            String pair = row.scope() + "|" + row.roleCode();
            if (row.deleted()) {
                knownPairs.remove(pair);
                executionAfter.remove(pair);
            } else {
                knownPairs.add(pair);
                executionAfter.put(pair, row.isExecution());
            }
        }
        Set<String> knownRoles = new LinkedHashSet<>();
        for (String pair : knownPairs) {
            knownRoles.add(pair.substring(pair.indexOf('|') + 1));
        }
        for (Row row : rows) {
            if (row.deleted() || row.requires().isEmpty()) {
                continue;
            }
            for (String dep : row.requires().split(",")) {
                if (!knownRoles.contains(dep)) {
                    return ctx.error(1001, "依赖的角色不存在：" + dep + "（被 " + scopeLabel(row.scope())
                            + " / " + row.roleCode() + " 引用——先声明该角色，或去掉这条依赖）");
                }
            }
        }
        // **执行角色恰一个**：合并视图里被标记的行 >1 即拒绝（1005 点名，不静默）
        List<String> flaggedNames = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : executionAfter.entrySet()) {
            if (entry.getValue() == 1) {
                flaggedNames.add(entry.getKey().replace("|", " / "));
            }
        }
        if (flaggedNames.size() > 1) {
            return ctx.error(1005, "执行角色只能有一个：已标记 " + String.join("、", flaggedNames)
                    + "——先取消其它的执行角色标记，再保存");
        }

        // ---------- 第三遍：落库（deleted 软删；其余幂等 upsert：update 0 行则 insert） ----------
        int saved = 0;
        int removed = 0;
        for (Row row : rows) {
            if (row.deleted()) {
                ctx.db.execute(ctx.sql("spec-performance.engineComponent.delete"),
                        Arrays.asList(row.scope(), row.roleCode()));
                removed++;
                continue;
            }
            int updated = ctx.db.execute(ctx.sql("spec-performance.engineComponent.upsert"), Arrays.asList(
                    row.roleName(), row.isExecution(), row.deployKind(), row.requires(), row.packRefs(),
                    row.defaultsJson(), row.capabilities(), row.scope(), row.roleCode()));
            if (updated == 0) {
                ctx.db.insert(ctx.sql("spec-performance.engineComponent.insert"), Arrays.asList(
                        row.scope(), row.roleCode(), row.roleName(), row.isExecution(), row.deployKind(),
                        row.requires(), row.packRefs(), row.defaultsJson(), row.capabilities()));
            }
            saved++;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("saved", saved);
        result.put("deleted", removed);
        return ctx.ok(result);
    }

    /** 归属口径：引擎 code（小写）或空串＝平台共享。 */
    private static String scopeOf(Object raw) {
        String scope = PerfSupport.text(raw, null);
        return scope == null ? "" : scope.trim().toLowerCase(Locale.ROOT);
    }

    /** 错误消息里的归属叫法（空串是「平台共享」，直接说引擎名会误导）。 */
    private static String scopeLabel(String scope) {
        return scope.isEmpty() ? "平台共享" : scope;
    }

    /** 逐个校角色码形态（静默转小写）；有不合格的回 null。 */
    private static List<String> normalizeRoleCodes(List<String> tokens) {
        List<String> out = new ArrayList<>();
        for (String token : tokens) {
            String code = token.trim().toLowerCase(Locale.ROOT);
            if (!ROLE_CODE_PATTERN.matcher(code).matches()) {
                return null;
            }
            if (!out.contains(code)) {
                out.add(code);
            }
        }
        return out;
    }

    /** 是否是一段能解析的 JSON 文本（与 OpsSupport 同判据——插件之间不互调私有方法，故本域自持一份）。 */
    private static boolean isJson(String text) {
        String trimmed = text.trim();
        if (!(trimmed.startsWith("{") || trimmed.startsWith("["))) {
            return false;
        }
        try {
            // **Jackson 3**：readTree 回 Object（不是旧版 JsonNode），判非空即可
            return JSON.readTree(trimmed) != null;
        } catch (Exception ignored) {
            return false;
        }
    }
}
