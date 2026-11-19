package com.bb_docs.hermitix.orbit.web;

import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 追踪上下文（TID）：**由后端生成**、写入 / 清理 MDC。
 *
 * <p>MDC 里带出 TID，日志模板（logback `%X{traceId}`）才能按 TID 检索——这是「页面复制 TID →
 * 检索日志定位根因」闭环的日志侧保证。TID 必须由后端生成（不沿用入站头），否则页面上的 TID
 * 与服务端日志无对应，检索必落空。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
class TraceContextTests {

    /** 标准 UUID 正则（36 位、带连字符的小写十六进制）。 */
    private static final String UUID = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @Test
    void generatesUuidAndWritesMdc() {
        String id = TraceContext.start();
        assertTrue(id.matches(UUID), "后端生成的 TID 应为标准 UUID：" + id);
        assertEquals(id, TraceContext.current(), "current() 应回同一个 TID");
        assertEquals(id, MDC.get(TraceContext.MDC_KEY), "MDC 里应有该 TID（供日志检索）");
        TraceContext.clear();
        assertNull(MDC.get(TraceContext.MDC_KEY), "清理后 MDC 不应残留 TID（防线程复用串号）");
        assertNull(TraceContext.current());
    }

    @Test
    void eachRequestGetsItsOwnId() {
        // 不沿用任何入站值：连续两次必不相同（每次都是新生成）
        assertNotEquals(TraceContext.start(), TraceContext.start());
    }
}
