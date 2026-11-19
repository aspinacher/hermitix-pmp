package com.bb_docs.hermitix.orbit.audit;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 审计公共小工具 {@link AuditSupport}（包内可见，纯函数）。
 *
 * <p>三件在「请求后钩子」里每次请求都要跑的事：把库里的 0/1 归一成布尔、从路径里切出模块段、按 HTTP 方法给动作起中文名。</p>
 *
 * @author aspinacher
 * @since 2026-11-05
 */
class AuditSupportTests {

    @Test
    void truthyNormalizesBooleanAndNumber() {
        assertTrue(AuditSupport.truthy(Boolean.TRUE));
        assertFalse(AuditSupport.truthy(Boolean.FALSE));
        assertTrue(AuditSupport.truthy(1));
        assertFalse(AuditSupport.truthy(0));
        assertTrue(AuditSupport.truthy(2));
    }

    @Test
    void truthyOnlyTrustsRealBooleanAndNumber() {
        assertFalse(AuditSupport.truthy(null), "null 不算真");
        assertFalse(AuditSupport.truthy("1"), "字符串 \"1\" 不认（只认 Boolean / Number）");
        assertFalse(AuditSupport.truthy("true"));
    }

    @Test
    void moduleOfTakesThirdSegment() {
        assertEquals("audit-logs", AuditSupport.moduleOf("/api/v1/audit-logs"));
        assertEquals("defects", AuditSupport.moduleOf("/api/v1/defects/5"));
        assertEquals("v1", AuditSupport.moduleOf("/api/v1"), "不足三段时退到第二段");
        assertNull(AuditSupport.moduleOf("/x"), "只有一段则无模块");
        assertNull(AuditSupport.moduleOf(null), "空路径无模块");
        assertNull(AuditSupport.moduleOf(""));
    }

    @Test
    void actionOfMapsMethodToChinese() {
        assertEquals("查询", AuditSupport.actionOf("GET"));
        assertEquals("新增", AuditSupport.actionOf("POST"));
        assertEquals("修改", AuditSupport.actionOf("PUT"));
        assertEquals("修改", AuditSupport.actionOf("PATCH"));
        assertEquals("删除", AuditSupport.actionOf("DELETE"));
        assertEquals("OPTIONS", AuditSupport.actionOf("OPTIONS"), "认不得的方法原样回");
        assertNull(AuditSupport.actionOf(null));
    }
}
