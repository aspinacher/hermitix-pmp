package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 规则列表（`GET /api/v1/policies/{profileId}/rules`，按 profile_id）。 */
public class PolicyRuleList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        // 路由声明的变量名是 {profileId}——pathId() 默认找 "id" 会 1001（S-25 修复暴露的同文件次生缺陷）。
        long profileId = ctx.pathId("profileId");
        List<Object> params = new ArrayList<>();
        params.add(profileId);
        // 先拼 where（` where 1 = 1`）再拼 whereProfile（以 ` and …` 开头）——
        // 不打底直接从 whereProfile 起拼会得到 `from pm_policy_rule and …`，
        // SQLite 宽容、MySQL 必 1064（S-25 / 上游 P-5）。
        String where = ctx.sql("kernel.policyRule.where") + ctx.sql("kernel.policyRule.whereProfile");
        String keyword = ctx.request.param("keyword");
        if (keyword != null && !keyword.isEmpty()) {
            where += ctx.sql("kernel.policyRule.whereKeyword");
            params.add("%" + keyword + "%");
            params.add("%" + keyword + "%");
        }

        Map<String, Object> page = ctx.db.page(
                ctx.sql("kernel.policyRule.list") + where + ctx.sql("kernel.policyRule.listOrder"),
                ctx.sql("kernel.policyRule.count") + where,
                params, ctx.getPageNum(), ctx.getPageSize());
        return ctx.ok(page);
    }
}
