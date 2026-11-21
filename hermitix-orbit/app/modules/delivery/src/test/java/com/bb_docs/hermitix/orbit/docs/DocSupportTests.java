package com.bb_docs.hermitix.orbit.docs;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 文档模块公共小工具（{@link DocSupport}）的纯函数：文档类型白名单、数字解析、参数表追加。
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class DocSupportTests {

    @Test
    void kindWhitelistsAndFallsBackToMarkdown() {
        assertEquals("MARKDOWN", DocSupport.kind(null));
        assertEquals("MINDMAP", DocSupport.kind(" mindmap "));
        assertEquals("MARKDOWN", DocSupport.kind("nope"));
    }

    @Test
    void asLongAcceptsNumbersAndNumericStrings() {
        assertEquals(5L, DocSupport.asLong(5));
        assertEquals(-1L, DocSupport.asLong("-1"));
        assertNull(DocSupport.asLong("x"));
        assertNull(DocSupport.asLong(null));
    }

    @Test
    void appendDoesNotMutateOriginal() {
        List<Object> base = new ArrayList<>(List.of("a"));
        List<Object> next = DocSupport.append(base, "b");
        assertEquals(List.of("a"), base);
        assertEquals(List.of("a", "b"), next);
    }
}
