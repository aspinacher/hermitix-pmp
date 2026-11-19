package com.bb_docs.hermitix.orbit.policy;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单条规则求值结果（{@link Violation}）的纯单测：严格度 × 是否通过 → 阻断 / 告警判定，以及
 * 序列化进信封时的字段完整性。
 *
 * <p>判定口径很关键：`BLOCK` **且未通过**才阻断——通过了的规则（哪怕严格度是 BLOCK）不能拦住请求；
 * 同理 `WARN` 只在未通过时才是告警。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class ViolationTests {

    private static Violation violation(String strictness, boolean passed) {
        return new Violation("R-1", "defect", "缺陷", "hasCase", strictness, "说明", "https://doc/R-1", passed);
    }

    @Test
    void blockOnlyWhenStrictAndFailed() {
        assertTrue(violation("BLOCK", false).isBlock(), "BLOCK 未通过 → 阻断");
        assertFalse(violation("BLOCK", true).isBlock(), "BLOCK 已通过 → 不阻断");
        assertTrue(violation("block", false).isBlock(), "严格度大小写不敏感（小写 block 也算阻断）");
        assertFalse(violation("WARN", false).isBlock(), "WARN 不是阻断");
    }

    @Test
    void warnOnlyWhenStrictAndFailed() {
        assertTrue(violation("WARN", false).isWarn(), "WARN 未通过 → 告警");
        assertFalse(violation("WARN", true).isWarn(), "WARN 已通过 → 不告警");
        assertTrue(violation("warn", false).isWarn(), "严格度大小写不敏感");
        assertFalse(violation("BLOCK", false).isWarn(), "BLOCK 不是告警");
    }

    @Test
    void toMapCarriesEveryField() {
        Map<String, Object> map = violation("BLOCK", false).toMap();

        assertEquals("R-1", map.get("ruleCode"));
        assertEquals("defect", map.get("type"));
        assertEquals("缺陷", map.get("target"));
        assertEquals("hasCase", map.get("predicate"));
        assertEquals("BLOCK", map.get("strictness"));
        assertEquals("说明", map.get("message"));
        assertEquals("https://doc/R-1", map.get("docUrl"));
        assertEquals(false, map.get("passed"), "通过与否原样带给前端（决定提示样式）");
        assertEquals(8, map.size(), "字段不多不少");
    }

    @Test
    void toStringNamesTheRuleAndResult() {
        String text = violation("WARN", true).toString();

        assertTrue(text.contains("ruleCode='R-1'"), text);
        assertTrue(text.contains("strictness='WARN'"), text);
        assertTrue(text.contains("passed=true"), text);
    }

    @Test
    void fieldsArePublicAndReadable() {
        Violation v = violation("WARN", false);
        // 记录式暴露的证据：字段直读可用于日志 / 审计
        assertSame("R-1", v.ruleCode);
        assertSame("WARN", v.strictness);
        assertFalse(v.passed);
    }
}
