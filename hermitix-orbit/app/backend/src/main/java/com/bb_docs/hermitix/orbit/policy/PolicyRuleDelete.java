package com.bb_docs.hermitix.orbit.policy;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.List;
import java.util.Map;

/**
 * 删除规则（`DELETE /api/v1/policies/{profileId}/rules/{ruleId}`）。
 *
 * <p><b>归属校验（S-77）</b>：只删**路径声明的那个规范档**下的规则——`where id = ? and profile_id = ?`。
 * 否则任何档案路径都能删掉别的档案的规则（越权）。删不到（不存在或不属于该档）回 1004，**不静默成功**。</p>
 */
public class PolicyRuleDelete implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long ruleId = ctx.pathId("ruleId");
        long profileId = ctx.pathId("profileId");
        int removed = ctx.db.execute(ctx.sql("policy.rule.delete"), List.of(ruleId, profileId));
        if (removed == 0) {
            return ctx.error(1004, "规则不存在（或不属于该规范档）");
        }
        return ctx.ok(Map.of("id", ruleId));
    }
}
