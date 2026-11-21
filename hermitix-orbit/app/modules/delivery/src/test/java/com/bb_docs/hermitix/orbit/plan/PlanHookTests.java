package com.bb_docs.hermitix.orbit.plan;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计划的**外部触发令牌**（{@link PlanHook}）与**匿名触发口**（{@link PlanHookTrigger}）。
 *
 * <p>钉的是四件事：① **token 即凭据**——启用了才有令牌，停用即视为失效（回显 null）；
 * `rotateToken` 换新令牌（旧链接即刻作废）；② **不存在的计划报 1004**（令牌不能挂到空气上）；
 * ③ **分支过滤只认包含**——`branchFilter` 非空时只在该事件的分支 / ref 包含它时才触发，
 * 不匹配**不算错误**（`triggered=false`，很多 webhook 会推所有分支）；④ **触发即登记执行**
 * （`trigger_type='HOOK'`，操作人记成 webhook）。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
class PlanHookTests extends PlanTestBase {

    // ── 令牌管理（PlanHook） ────────────────────────────────────────────

    /** **没配过** hook → 停用、无令牌。 */
    @Test
    void hookGetWhenNotConfigured() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanHook().handle(
                contextWithPath("GET", null, String.valueOf(planId))));

        assertFalse((Boolean) result.get("enabled"), "没配过 → 停用");
        assertNull(result.get("token"), "停用不回显令牌");
        assertNull(result.get("branchFilter"));
    }

    /** **启用** hook → 生成令牌并回显。 */
    @Test
    void enablingCreatesToken() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);

        Map<String, Object> result = data(new PlanHook().handle(
                contextWithPath("PUT", body("enabled", true), String.valueOf(planId))));

        assertTrue((Boolean) result.get("enabled"));
        assertNotNull(result.get("token"), "启用即有令牌");
        assertEquals(1L, db.count("select count(1) from plan_hook"), "落一行");
    }

    /** **停用** → 令牌不再回显（停用即失效）。 */
    @Test
    void disablingHidesToken() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        new PlanHook().handle(contextWithPath("PUT", body("enabled", true), String.valueOf(planId)));

        Map<String, Object> result = data(new PlanHook().handle(
                contextWithPath("PUT", body("enabled", false), String.valueOf(planId))));

        assertFalse((Boolean) result.get("enabled"));
        assertNull(result.get("token"), "停用 → 不回显令牌");
    }

    /** **不旋转**再次保存 → 令牌保持不变（不能每次编辑都悄悄换链接）。 */
    @Test
    void savingWithoutRotateKeepsToken() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        String first = (String) data(new PlanHook().handle(
                contextWithPath("PUT", body("enabled", true), String.valueOf(planId)))).get("token");

        String again = (String) data(new PlanHook().handle(
                contextWithPath("PUT", body("enabled", true), String.valueOf(planId)))).get("token");

        assertEquals(first, again, "不旋转 → 令牌不变");
    }

    /** **`rotateToken`** → 换新令牌，且**旧令牌即刻失效**（旧链接作废）。 */
    @Test
    void rotateTokenIssuesANewOne() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        String first = (String) data(new PlanHook().handle(
                contextWithPath("PUT", body("enabled", true), String.valueOf(planId)))).get("token");

        String rotated = (String) data(new PlanHook().handle(
                contextWithPath("PUT", body("enabled", true, "rotateToken", true),
                        String.valueOf(planId)))).get("token");

        assertNotNull(rotated);
        assertNotEquals(first, rotated, "旋转 → 令牌换新");
        assertEquals(1004, code(trigger(first, body())), "旧令牌即刻失效");
        assertTrue((Boolean) data(trigger(rotated, body())).get("triggered"), "新令牌可用");
    }

    /** **分支过滤**持久化，GET 能读回。 */
    @Test
    void branchFilterIsPersisted() {
        long planId = insertPlan("计划甲", "DRAFT", "MANUAL", null);
        new PlanHook().handle(contextWithPath("PUT",
                body("enabled", true, "branchFilter", "main"), String.valueOf(planId)));

        Map<String, Object> result = data(new PlanHook().handle(
                contextWithPath("GET", null, String.valueOf(planId))));

        assertEquals("main", result.get("branchFilter"));
    }

    /** **计划不存在** → 1004（令牌不能挂到空气上）。 */
    @Test
    void unknownPlanIsRejected() {
        assertEquals(1004, code(new PlanHook().handle(
                contextWithPath("PUT", body("enabled", true), "999"))), "不存在 → 1004");
        assertEquals(0L, db.count("select count(1) from plan_hook"), "不落 hook");
    }

    // ── 匿名触发（PlanHookTrigger） ─────────────────────────────────────

    /** 触发：按令牌找到启用的计划 → 登记一条 `trigger_type='HOOK'` 的执行。 */
    @Test
    void triggerRegistersAHookExecution() {
        long planId = insertPlan("计划甲", "ACTIVE", "MANUAL", null);
        String token = enableHook(planId, null);

        Map<String, Object> result = data(trigger(token, body("ref", "refs/heads/main")));

        assertTrue((Boolean) result.get("triggered"));
        long execId = ((Number) result.get("executionId")).longValue();
        Map<String, Object> row = db.one(
                "select trigger_type, operator, status, plan_id from plan_execution where id = ?",
                java.util.List.of(execId));
        assertEquals("HOOK", row.get("trigger_type"), "外部触发");
        assertEquals("webhook", row.get("operator"), "操作人记成 webhook");
        assertEquals(planId, ((Number) row.get("plan_id")).longValue());
    }

    /** **令牌无效 / 已停用** → 1004。 */
    @Test
    void unknownOrDisabledTokenIsRejected() {
        assertEquals(1004, code(trigger("不存在的令牌", body())), "查不到 → 1004");

        long planId = insertPlan("计划甲", "ACTIVE", "MANUAL", null);
        String token = enableHook(planId, null);
        new PlanHook().handle(contextWithPath("PUT", body("enabled", false), String.valueOf(planId)));
        assertEquals(1004, code(trigger(token, body())), "已停用 → 1004");
    }

    /** **分支匹配走查询串**（`?ref=`）→ 触发。 */
    @Test
    void branchMatchesViaQueryString() {
        long planId = insertPlan("计划甲", "ACTIVE", "MANUAL", null);
        String token = enableHook(planId, "main");

        Map<String, Object> result = data(trigger(token, body(), "refs/heads/main"));

        assertTrue((Boolean) result.get("triggered"), "'refs/heads/main' 含 'main' → 触发");
    }

    /** **分支匹配走请求体**（webhook 常见字段 `branch`）→ 触发。 */
    @Test
    void branchMatchesViaBody() {
        long planId = insertPlan("计划甲", "ACTIVE", "MANUAL", null);
        String token = enableHook(planId, "main");

        Map<String, Object> result = data(trigger(token, body("branch", "main")));

        assertTrue((Boolean) result.get("triggered"), "体里 branch=main 命中过滤 → 触发");
    }

    /** **分支不匹配** → `triggered=false`（不算错误），且不登记执行。 */
    @Test
    void branchMismatchIsSkippedNotAnError() {
        long planId = insertPlan("计划甲", "ACTIVE", "MANUAL", null);
        String token = enableHook(planId, "main");

        Map<String, Object> result = data(trigger(token, body("ref", "refs/heads/dev")));

        assertEquals(Boolean.FALSE, result.get("triggered"), "分支不匹配 → 不触发");
        assertNotNull(result.get("reason"), "给出原因");
        assertEquals(0L, db.count("select count(1) from plan_execution"), "不登记执行");
    }

    /** **取不到分支**（载荷里没有任何 ref 字段、也无查询串）→ 视为不匹配、不触发。 */
    @Test
    void missingBranchIsTreatedAsMismatch() {
        long planId = insertPlan("计划甲", "ACTIVE", "MANUAL", null);
        String token = enableHook(planId, "main");

        Map<String, Object> result = data(trigger(token, body("something", "别的")));

        assertEquals(Boolean.FALSE, result.get("triggered"), "取不到分支 → 不触发");
        assertEquals(0L, db.count("select count(1) from plan_execution"));
    }

    /** 设了 **branchFilter 为空**（未设过滤）→ 任何事件都触发。 */
    @Test
    void noFilterTriggersOnAnyEvent() {
        long planId = insertPlan("计划甲", "ACTIVE", "MANUAL", null);
        String token = enableHook(planId, null);

        Map<String, Object> result = data(trigger(token, body()));

        assertTrue((Boolean) result.get("triggered"), "没设过滤 → 都触发");
    }

    // ── 助手 ────────────────────────────────────────────────────────────

    /** 经 {@link PlanHook} 启用令牌，返回令牌串。 */
    private String enableHook(long planId, String branchFilter) {
        Map<String, Object> request = body("enabled", true);
        if (branchFilter != null) {
            request.put("branchFilter", branchFilter);
        }
        new PlanHook().handle(contextWithPath("PUT", request, String.valueOf(planId)));
        return (String) db.one("select token from plan_hook where plan_id = ?",
                java.util.List.of(planId)).get("token");
    }

    /** 匿名触发：POST `/hooks/plans/{token}`（{@code pathVars.token}）。 */
    private Map<String, Object> trigger(String token, Map<String, Object> body) {
        return trigger(token, body, null);
    }

    /** 匿名触发，可带 `?ref=` 查询串。 */
    private Map<String, Object> trigger(String token, Map<String, Object> body, String ref) {
        Map<String, String> pathVars = new LinkedHashMap<>();
        pathVars.put("token", token);
        Map<String, String> params = new LinkedHashMap<>();
        if (ref != null) {
            params.put("ref", ref);
        }
        // requireProjectId 不适用（匿名口无项目）→ 用无项目的上下文
        return (Map<String, Object>) new PlanHookTrigger().handle(
                restContext("POST", body, params, pathVars));
    }

    /** 造一个**无项目 / 无用户**的上下文（匿名触发口用）。 */
    private com.bb_docs.hermitix.orbit.script.ScriptContext restContext(String method, Map<String, Object> body,
                                                                 Map<String, String> params, Map<String, String> pathVars) {
        com.bb_docs.hermitix.orbit.script.ScriptContext ctx = new com.bb_docs.hermitix.orbit.script.ScriptContext(db);
        ctx.request = request(method, body, params, pathVars);
        return ctx;
    }
}
