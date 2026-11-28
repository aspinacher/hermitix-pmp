package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 测试流程规范引擎 {@link PolicyEngine} 的核心用例：
 * 谓词库真值表、规则求值、全局∩项目作用域合并（取更严）、处理器校验、强制器短路。
 *
 * <p>夹具见 {@link PolicyEngineTestBase}；分支 / 守卫用例在 {@link PolicyEngineBranchesTests}。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
class PolicyEngineTests extends PolicyEngineTestBase {

    @Test
    void requiredFieldMissingIsBlock() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "BLOCK", "复现步骤必填");

        PolicyEngine engine = new PolicyEngine(db);
        List<Violation> violations = engine.evaluate(context(Map.of("title", "只给标题")), "create",
                "defect:create", "defect", null);
        assertViolation(violations, "defect.create.requireSteps", "BLOCK");
        assertTrue(violations.stream().anyMatch(Violation::isBlock));
    }

    @Test
    void requiredFieldPresentIsOk() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "BLOCK", "复现步骤必填");

        PolicyEngine engine = new PolicyEngine(db);
        List<Violation> violations = engine.evaluate(
                context(Map.of("title", "有标题", "steps", "先点登录")), "create", "defect:create", "defect", null);
        assertTrue(violations.isEmpty());
    }

    @Test
    void requiredFieldIfConditional() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.create.severityIfP0", "MANDATORY", "defect:create", "requiredFieldIf",
                JSON.writeValueAsString(Map.of("whenField", "severity", "whenValue", "P0", "thenField", "module")),
                "BLOCK", "P0 缺陷必填模块");

        PolicyEngine engine = new PolicyEngine(db);
        // severity != P0 → 不触发
        assertTrue(engine.evaluate(context(Map.of("severity", "P1")), "create", "defect:create", "defect", null).isEmpty());
        // severity == P0 且 module 缺失 → 阻断
        List<Violation> v = engine.evaluate(context(Map.of("severity", "P0")), "create", "defect:create", "defect", null);
        assertViolation(v, "defect.create.severityIfP0", "BLOCK");
        // severity == P0 且 module 填了 → 通过
        assertTrue(engine.evaluate(
                context(Map.of("severity", "P0", "module", "支付")), "create", "defect:create", "defect", null).isEmpty());
    }

    @Test
    void linkedEntityPassesWhenLinked() throws Exception {
        // 建一条缺陷并给它关联一个用例（m11_defect_link）
        db.execute("insert into m11_defect (id, project_id, work_type, title, status, create_time, update_time, is_deleted) " +
                "values (1, ?, ?, '有关联', 'NEW', '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)", List.of(PROJECT, TYPE));
        db.execute("insert into m11_defect_link (id, defect_id, ref_type, ref_id) values (1, 1, 'case', 100)",
                List.of());

        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.transition.verified.requireCase", "TRANSITION", "defect:transition", "linkedEntity",
                JSON.writeValueAsString(Map.of("entityType", "case")), "BLOCK", "验证前须关联用例");

        PolicyEngine engine = new PolicyEngine(db);
        ScriptContext ctx = context(new LinkedHashMap<>());
        List<Violation> violations = engine.evaluate(ctx, "transition", "defect:transition", "defect", "1");
        assertTrue(violations.isEmpty(), "已关联用例时不应阻断");
    }

    @Test
    void linkedEntityBlocksWhenNotLinked() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.transition.verified.requireCase", "TRANSITION", "defect:transition", "linkedEntity",
                JSON.writeValueAsString(Map.of("entityType", "case")), "BLOCK", "验证前须关联用例");

        PolicyEngine engine = new PolicyEngine(db);
        ScriptContext ctx = context(new LinkedHashMap<>());
        List<Violation> violations = engine.evaluate(ctx, "transition", "defect:transition", "defect", "999999");
        assertViolation(violations, "defect.transition.verified.requireCase", "BLOCK");
    }

    @Test
    void scopeMergeTakesStricter() {
        long global = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(global, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "BLOCK", "全局 BLOCK");

        long project = insertProfile("PROJECT", PROJECT, TYPE, "项目档", "WARN");
        insertRule(project, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "WARN", "项目 WARN");

        PolicyEngine engine = new PolicyEngine(db);
        List<Map<String, Object>> rules = engine.effectiveRules(PROJECT, TYPE);
        assertEquals(1, rules.size(), "同 code 合并为一条");
        assertEquals("BLOCK", rules.get(0).get("strictness"), "取更严：BLOCK 胜过 WARN");
    }

    @Test
    void scopeMergeKeepsDistinctCodes() {
        long global = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(global, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "BLOCK", "全局");

        long project = insertProfile("PROJECT", PROJECT, TYPE, "项目档", "BLOCK");
        insertRule(project, "defect.create.requireOwner", "MANDATORY", "defect:create", "ownerSet",
                JSON.writeValueAsString(Map.of("ownerField", "assignee")), "BLOCK", "项目另一条");

        PolicyEngine engine = new PolicyEngine(db);
        List<Map<String, Object>> rules = engine.effectiveRules(PROJECT, TYPE);
        assertEquals(2, rules.size(), "不同 code 保留两条");
    }

    @Test
    void unknownPredicateDoesNotBlock() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "defect.create.unknownPred", "MANDATORY", "defect:create", "noSuchPredicate",
                null, "BLOCK", "未知谓词");

        PolicyEngine engine = new PolicyEngine(db);
        List<Violation> violations = engine.evaluate(context(Map.of("title", "x")), "create", "defect:create",
                "defect", null);
        // 未知谓词：记为通过（不阻断主流程），不产生 isBlock 的违规
        assertFalse(violations.stream().anyMatch(Violation::isBlock), "未知谓词不应阻断");
    }

    @Test
    void childCountAtLeastPassesWhenEnoughRows() throws Exception {
        db.execute("insert into m11_defect (id, project_id, work_type, title, status, create_time, update_time, is_deleted) " +
                "values (1, ?, ?, 'x', 'NEW', '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)", List.of(PROJECT, TYPE));
        db.execute("insert into m11_defect_link (id, defect_id, ref_type, ref_id) values (1, 1, 'case', 100)", List.of());
        db.execute("insert into m11_defect_link (id, defect_id, ref_type, ref_id) values (2, 1, 'case', 101)", List.of());

        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.create.childCount", "MANDATORY", "defect:create", "childCountAtLeast",
                JSON.writeValueAsString(Map.of("table", "m11_defect_link", "idColumn", "defect_id", "minCount", 2)),
                "BLOCK", "至少关联两个对象");

        PolicyEngine engine = new PolicyEngine(db);
        ScriptContext ctx = context(new LinkedHashMap<>());
        List<Violation> violations = engine.evaluate(ctx, "create", "defect:create", "defect", "1");
        assertTrue(violations.isEmpty(), "子项数达标时不应阻断");
    }

    @Test
    void childCountAtLeastBlocksWhenNotEnough() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.create.childCount", "MANDATORY", "defect:create", "childCountAtLeast",
                JSON.writeValueAsString(Map.of("table", "m11_defect_link", "idColumn", "defect_id", "minCount", 3)),
                "BLOCK", "至少关联三个对象");

        PolicyEngine engine = new PolicyEngine(db);
        ScriptContext ctx = context(new LinkedHashMap<>());
        List<Violation> violations = engine.evaluate(ctx, "create", "defect:create", "defect", "999999");
        assertViolation(violations, "defect.create.childCount", "BLOCK");
    }

    @Test
    void statusInPassesWhenStatusInList() throws Exception {
        db.execute("insert into m11_defect (id, project_id, work_type, title, status, create_time, update_time, is_deleted) " +
                "values (1, ?, ?, 'x', 'ASSIGNED', '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)", List.of(PROJECT, TYPE));

        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.transition.statusIn", "TRANSITION", "defect:transition", "statusIn",
                JSON.writeValueAsString(Map.of("statuses", java.util.List.of("ASSIGNED", "FIXING"))),
                "BLOCK", "只能从指定状态流转");

        PolicyEngine engine = new PolicyEngine(db);
        ScriptContext ctx = context(new LinkedHashMap<>());
        List<Violation> violations = engine.evaluate(ctx, "transition", "defect:transition", "defect", "1");
        assertTrue(violations.isEmpty(), "当前状态在集合内时不应阻断");
    }

    @Test
    void requiredFieldIfWhenConditionFalseIsOk() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.create.severityIfP0", "MANDATORY", "defect:create", "requiredFieldIf",
                JSON.writeValueAsString(Map.of("whenField", "severity", "whenValue", "P0", "thenField", "module")),
                "BLOCK", "P0 缺陷必填模块");

        PolicyEngine engine = new PolicyEngine(db);
        // severity != P0 → 条件不满足，直接通过
        assertTrue(engine.evaluate(context(Map.of("severity", "P1")), "create", "defect:create", "defect", null).isEmpty());

        // 参数缺失（field 为空）→ 谓词不阻断，避免误配
        insertRule(profile, "defect.create.fieldEmpty", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "")), "BLOCK", "空字段");
        assertTrue(engine.evaluate(context(Map.of("title", "x")), "create", "defect:create", "defect", null).isEmpty());
    }

    @Test
    void statusInParamsNotListIsOk() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.transition.statusIn", "TRANSITION", "defect:transition", "statusIn",
                JSON.writeValueAsString(Map.of("statuses", "ASSIGNED")), "BLOCK", "statuses 不是数组");

        PolicyEngine engine = new PolicyEngine(db);
        ScriptContext ctx = context(new LinkedHashMap<>());
        List<Violation> violations = engine.evaluate(ctx, "transition", "defect:transition", "defect", "1");
        assertTrue(violations.isEmpty());
    }

    @Test
    void linkedEntityEmptyEntityTypeIsOk() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.transition.requireCase", "TRANSITION", "defect:transition", "linkedEntity",
                JSON.writeValueAsString(Map.of("entityType", "")), "BLOCK", "实体类型为空");

        PolicyEngine engine = new PolicyEngine(db);
        ScriptContext ctx = context(new LinkedHashMap<>());
        List<Violation> violations = engine.evaluate(ctx, "transition", "defect:transition", "defect", "1");
        assertTrue(violations.isEmpty());
    }

    @Test
    void childCountAtLeastParamsNullIsOk() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.create.childCount", "MANDATORY", "defect:create", "childCountAtLeast",
                "{}", "BLOCK", "参数为空");

        PolicyEngine engine = new PolicyEngine(db);
        ScriptContext ctx = context(new LinkedHashMap<>());
        List<Violation> violations = engine.evaluate(ctx, "create", "defect:create", "defect", "1");
        assertTrue(violations.isEmpty());
    }

    @Test
    void warnStrictnessOnlyRecordsNotBlock() {
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "WARN");
        insertRule(profile, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "WARN", "复现步骤必填（告警）");

        PolicyEngine engine = new PolicyEngine(db);
        List<Violation> violations = engine.evaluate(context(Map.of("title", "无步骤")), "create", "defect:create",
                "defect", null);
        assertViolation(violations, "defect.create.requireSteps", "WARN");
        assertTrue(violations.stream().anyMatch(Violation::isWarn));
        assertFalse(violations.stream().anyMatch(Violation::isBlock));
    }

    @Test
    void upsertRuleValidationPaths() {
        PolicyRuleUpsert handler = new PolicyRuleUpsert();
        ScriptContext ctx = context(new LinkedHashMap<>());
        ctx.request.pathVars = new java.util.LinkedHashMap<>();
        // 生产路由是 {profileId}（见 module.json）——测试上下文要喂对变量名（S-25 次生修复带出的测试偏差）
        ctx.request.pathVars.put("profileId", "1");

        Map<String, Object> badType = new java.util.LinkedHashMap<>();
        badType.put("code", "x"); badType.put("type", "BAD"); badType.put("target", "defect:create");
        badType.put("predicate", "requiredField"); badType.put("strictness", "BLOCK");
        assertEquals(1001, envelope(handler.handle(ctx)).get("code"));

        Map<String, Object> badStrictness = new java.util.LinkedHashMap<>();
        badStrictness.put("code", "x"); badStrictness.put("type", "MANDATORY"); badStrictness.put("target", "defect:create");
        badStrictness.put("predicate", "requiredField"); badStrictness.put("strictness", "SOFT");
        assertEquals(1001, envelope(handler.handle(ctx)).get("code"));
    }

    @Test
    void upsertProfileValidationPaths() {
        PolicyProfileUpsert handler = new PolicyProfileUpsert();
        ScriptContext ctx = context(new LinkedHashMap<>());
        ctx.request.pathVars = new java.util.LinkedHashMap<>();

        Map<String, Object> badScope = new java.util.LinkedHashMap<>();
        badScope.put("scope", "OTHER"); badScope.put("name", "n");
        assertEquals(1001, envelope(handler.handle(ctx)).get("code"));

        Map<String, Object> missingProject = new java.util.LinkedHashMap<>();
        missingProject.put("scope", "PROJECT"); missingProject.put("name", "n");
        assertEquals(1001, envelope(handler.handle(ctx)).get("code"));
    }

    @Test
    void policyEngineEmptyRulesIsOk() {
        PolicyEngine engine = new PolicyEngine(db);
        List<Violation> violations = engine.evaluate(context(Map.of("title", "x")), "create", "defect:create",
                "defect", null);
        assertTrue(violations.isEmpty());
    }

    @Test
    void enforcerBlockThrowsAndWarnPasses() throws Exception {
        // 插一条 BLOCK 规则：复现步骤缺失 → enforce 应抛 ApiException(1006)
        long profile = insertProfile("GLOBAL", null, null, "全局规范", "BLOCK");
        insertRule(profile, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "BLOCK", "复现步骤必填");

        PolicyEngine engine = new PolicyEngine(db);
        PolicyEnforcer enforcer = new PolicyEnforcer(engine, db);
        ScriptContext ctx = context(Map.of("title", "无步骤"));
        ApiException ex = assertThrows(ApiException.class, () ->
                enforcer.enforce(ctx, "create", "defect:create", "defect", null));
        assertEquals(1006, ex.getCode());

        // 改成 WARN 后应放行且不抛
        db.execute("update pm_policy_rule set strictness = 'WARN' where code = 'defect.create.requireSteps'",
                java.util.List.of());
        boolean ok = enforcer.enforce(context(Map.of("title", "无步骤")), "create", "defect:create", "defect", null);
        assertTrue(ok);
    }
}
