package com.bb_docs.hermitix.orbit.policy;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link PolicyEngine} 的分支 / 守卫用例：谓词参数的缺失与不全、target 通配与空值、
 * 谓词抛异常兜底、params JSON 解析边界、状态流转门（含 S-200 回归）。
 *
 * <p>夹具见 {@link PolicyEngineTestBase}；核心求值用例在 {@link PolicyEngineTests}。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class PolicyEngineBranchesTests extends PolicyEngineTestBase {

    @Test
    void guardsSkipWhenParamsMissing() {
        // 五条谓词在 params=null 时应「参数缺失即放行」——避免误配把合规请求全拦（防呆口子要真跑过）
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "g.requiredFieldIf", "MANDATORY", "defect:create", "requiredFieldIf", null, "BLOCK", "x");
        insertRule(profile, "g.linkedEntity", "TRANSITION", "defect:transition", "linkedEntity", null, "BLOCK", "x");
        insertRule(profile, "g.childCount", "MANDATORY", "defect:create", "childCountAtLeast", null, "BLOCK", "x");
        insertRule(profile, "g.statusIn", "TRANSITION", "defect:transition", "statusIn", null, "BLOCK", "x");
        insertRule(profile, "g.ownerSet", "MANDATORY", "defect:create", "ownerSet", null, "BLOCK", "x");

        PolicyEngine engine = new PolicyEngine(db);
        assertTrue(engine.evaluate(context(Map.of("title", "x", "assignee", "alice")), "create",
                "defect:create", "defect", null).isEmpty(), "params 缺失时不应阻断");
        assertTrue(engine.evaluate(context(new LinkedHashMap<>()), "transition",
                "defect:transition", "defect", null).isEmpty(), "params 缺失时不应阻断");
    }

    @Test
    void guardsSkipWhenSubjectIdBlankOrNonNumeric() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "g.linkedEntity", "TRANSITION", "defect:transition", "linkedEntity",
                JSON.writeValueAsString(Map.of("entityType", "case")), "BLOCK", "x");
        insertRule(profile, "g.childCount", "MANDATORY", "defect:create", "childCountAtLeast",
                JSON.writeValueAsString(Map.of("table", "m11_defect_link", "idColumn", "defect_id", "minCount", 1)),
                "BLOCK", "x");
        insertRule(profile, "g.statusIn", "TRANSITION", "defect:transition", "statusIn",
                JSON.writeValueAsString(Map.of("statuses", List.of("ASSIGNED"))), "BLOCK", "x");

        PolicyEngine engine = new PolicyEngine(db);
        // subjectId 为 null → 三个谓词都在 subjectId==null 守卫处放行
        assertTrue(engine.evaluate(context(new LinkedHashMap<>()), "transition",
                "defect:transition", "defect", null).isEmpty());
        assertTrue(engine.evaluate(context(new LinkedHashMap<>()), "create",
                "defect:create", "defect", null).isEmpty());
        // subjectId 非数字 → parseLong 回落 0 → id<=0 守卫放行
        assertTrue(engine.evaluate(context(new LinkedHashMap<>()), "transition",
                "defect:transition", "defect", "abc").isEmpty());
        assertTrue(engine.evaluate(context(new LinkedHashMap<>()), "create",
                "defect:create", "defect", "abc").isEmpty());
    }

    @Test
    void ownerSetPassesWhenSetAndBlocksWhenMissing() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "defect.create.requireOwner", "MANDATORY", "defect:create", "ownerSet",
                JSON.writeValueAsString(Map.of("ownerField", "assignee")), "BLOCK", "必须指定责任人");

        PolicyEngine engine = new PolicyEngine(db);
        assertTrue(engine.evaluate(context(Map.of("assignee", "alice")), "create", "defect:create",
                "defect", null).isEmpty(), "责任人已设置时放行");
        assertViolation(engine.evaluate(context(Map.of("title", "x")), "create", "defect:create",
                "defect", null), "defect.create.requireOwner", "BLOCK");
    }

    @Test
    void ownerSetNoFieldParamIsOk() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "defect.create.requireOwner", "MANDATORY", "defect:create", "ownerSet",
                JSON.writeValueAsString(Map.of("ownerField", "")), "BLOCK", "字段名为空");
        PolicyEngine engine = new PolicyEngine(db);
        assertTrue(engine.evaluate(context(Map.of("title", "x")), "create", "defect:create",
                "defect", null).isEmpty(), "ownerField 为空时放行（防误配）");
    }

    @Test
    void statusInBlocksWhenStatusNotInList() throws Exception {
        // S-200 回归：修前 currentStatus 少传参 → 查询失败 → 谓词异常被吞成通过 → 这里必红
        db.execute("insert into m11_defect (id, project_id, work_type, title, status, create_time, update_time, is_deleted) " +
                "values (1, ?, ?, 'x', 'FIXED', '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)", List.of(PROJECT, TYPE));

        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "defect.transition.statusIn", "TRANSITION", "defect:transition", "statusIn",
                JSON.writeValueAsString(Map.of("statuses", List.of("ASSIGNED", "FIXING"))), "BLOCK", "只能从指定状态流转");

        PolicyEngine engine = new PolicyEngine(db);
        assertViolation(engine.evaluate(context(new LinkedHashMap<>()), "transition", "defect:transition",
                "defect", "1"), "defect.transition.statusIn", "BLOCK");
    }

    @Test
    void statusInMatchesLaterElementInList() throws Exception {
        db.execute("insert into m11_defect (id, project_id, work_type, title, status, create_time, update_time, is_deleted) " +
                "values (1, ?, ?, 'x', 'ASSIGNED', '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)", List.of(PROJECT, TYPE));

        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        // 命中项排在第二个——覆盖「首元素不匹配、继续循环」
        insertRule(profile, "defect.transition.statusIn", "TRANSITION", "defect:transition", "statusIn",
                JSON.writeValueAsString(Map.of("statuses", List.of("FIXED", "ASSIGNED"))), "BLOCK", "x");

        PolicyEngine engine = new PolicyEngine(db);
        assertTrue(engine.evaluate(context(new LinkedHashMap<>()), "transition", "defect:transition",
                "defect", "1").isEmpty(), "命中集合内任一状态即放行");
    }

    @Test
    void statusInSubjectNotDefectSkips() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "case.transition.statusIn", "TRANSITION", "case:transition", "statusIn",
                JSON.writeValueAsString(Map.of("statuses", List.of("DONE"))), "BLOCK", "x");
        PolicyEngine engine = new PolicyEngine(db);
        // subject 非 defect → currentStatus 取不到 → 放行
        assertTrue(engine.evaluate(context(new LinkedHashMap<>()), "transition", "case:transition",
                "case", "1").isEmpty());
    }

    @Test
    void scopeMergeProjectBlockOverGlobalWarn() {
        // 全局 WARN、项目 BLOCK：项目加严 → 合并应取项目那条 BLOCK（isStricter 的另一分支）
        long global = insertProfile("GLOBAL", null, null, "全局", "WARN");
        insertRule(global, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "WARN", "全局 WARN");
        long project = insertProfile("PROJECT", PROJECT, TYPE, "项目档", "BLOCK");
        insertRule(project, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "BLOCK", "项目加严");

        PolicyEngine engine = new PolicyEngine(db);
        List<Map<String, Object>> rules = engine.effectiveRules(PROJECT, TYPE);
        assertEquals(1, rules.size(), "同 code 合并为一条");
        assertEquals("BLOCK", rules.get(0).get("strictness"), "项目 BLOCK 胜过全局 WARN");
    }

    @Test
    void targetMismatchOrNullSkipsRule() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "defect.create.requireSteps", "MANDATORY", "defect:create", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "BLOCK", "x");
        PolicyEngine engine = new PolicyEngine(db);
        // target 不同 → 规则跳过（还带着优先级的通配/相等判定）
        assertTrue(engine.evaluate(context(Map.of("title", "x")), "transition", "defect:transition",
                "defect", null).isEmpty());
        // target 为 null → 不匹配任何规则
        assertTrue(engine.evaluate(context(Map.of("title", "x")), "create", null,
                "defect", null).isEmpty());
    }

    @Test
    void targetWildcardMatchesPrefix() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "defect.any.requireSteps", "MANDATORY", "defect:*", "requiredField",
                JSON.writeValueAsString(Map.of("field", "steps")), "BLOCK", "缺陷任意动作");
        PolicyEngine engine = new PolicyEngine(db);
        // defect:* 命中 defect:create
        assertViolation(engine.evaluate(context(Map.of("title", "x")), "create", "defect:create",
                "defect", null), "defect.any.requireSteps", "BLOCK");
        // defect:* 不命中 case:create
        assertTrue(engine.evaluate(context(Map.of("title", "x")), "create", "case:create",
                "defect", null).isEmpty());
    }

    @Test
    void predicateThrowingIsTreatedAsPass() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "defect.create.boom", "MANDATORY", "defect:create", "boom", null, "BLOCK", "x");
        PolicyEngine engine = new PolicyEngine(db);
        // 注册一个必抛的谓词：谓词执行失败不应阻断主流程
        engine.register("boom", (ctx, params, subject, subjectId) -> {
            throw new IllegalStateException("谓词炸了");
        });
        assertTrue(engine.evaluate(context(Map.of("title", "x")), "create", "defect:create",
                "defect", null).isEmpty(), "谓词抛异常按通过处理");
    }

    @Test
    void malformedParamsJsonIsIgnored() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        // 非法 JSON → parseParams 返回 null → requiredField 参数缺失放行
        insertRule(profile, "defect.create.bad1", "MANDATORY", "defect:create", "requiredField", "{oops", "BLOCK", "x");
        // JSON 合法但不是对象（数组）→ 也按 null 处理
        insertRule(profile, "defect.create.bad2", "MANDATORY", "defect:create", "requiredField", "[1,2]", "BLOCK", "x");
        // 只有空白 → 按 null 处理
        insertRule(profile, "defect.create.bad3", "MANDATORY", "defect:create", "requiredField", "   ", "BLOCK", "x");
        PolicyEngine engine = new PolicyEngine(db);
        assertTrue(engine.evaluate(context(Map.of("title", "x")), "create", "defect:create",
                "defect", null).isEmpty());
    }

    @Test
    void requiredFieldIfPartialParamsIsOk() {
        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        // 参数不全（只有 whenField）→ 谓词放行，避免误配
        insertRule(profile, "defect.create.partial", "MANDATORY", "defect:create", "requiredFieldIf",
                JSON.writeValueAsString(Map.of("whenField", "severity")), "BLOCK", "参数不全");
        PolicyEngine engine = new PolicyEngine(db);
        assertTrue(engine.evaluate(context(Map.of("severity", "P0")), "create", "defect:create",
                "defect", null).isEmpty());
    }

    @Test
    void linkedEntityBlocksWhenRefTypeDiffers() throws Exception {
        db.execute("insert into m11_defect (id, project_id, work_type, title, status, create_time, update_time, is_deleted) " +
                "values (1, ?, ?, 'x', 'NEW', '2026-01-01 00:00:00', '2026-01-01 00:00:00', 0)", List.of(PROJECT, TYPE));
        // 已关联 'case'，但规则要的是 'requirement' → 遍历完所有关联仍不匹配 → 阻断
        db.execute("insert into m11_defect_link (id, defect_id, ref_type, ref_id) values (1, 1, 'case', 100)", List.of());

        long profile = insertProfile("GLOBAL", null, null, "全局", "BLOCK");
        insertRule(profile, "defect.transition.requireReq", "TRANSITION", "defect:transition", "linkedEntity",
                JSON.writeValueAsString(Map.of("entityType", "requirement")), "BLOCK", "须关联需求");
        PolicyEngine engine = new PolicyEngine(db);
        assertViolation(engine.evaluate(context(new LinkedHashMap<>()), "transition", "defect:transition",
                "defect", "1"), "defect.transition.requireReq", "BLOCK");
    }
}
