package com.bb_docs.hermitix.orbit.board;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 看板协作（H-15）与公共工具的**纯函数**单测（不依赖 DB / 网络）：`@提及`抽取、工时数值 / 文本解析、
 * Webhook 文本，以及 {@link BoardSupport} 的布尔 / 数字归一化、标签互转、颜色白名单、卡片 key。
 *
 * <p>{@link BoardSupport} 里带 ctx 的分支（作用域判定 / 画布归属 / 活动与事件）由 api_smoke 覆盖。</p>
 */
class BoardSupportTests {

    @Test
    void extractMentionsDedupAndOrder() {
        assertEquals(List.of("qa01", "dev01"), TodoCommentList.extractMentions("@qa01 看下 @dev01 @qa01"));
        assertTrue(TodoCommentList.extractMentions("没有提及").isEmpty());
    }

    @Test
    void worklogNumberAndTextParsing() {
        assertEquals(2.5, TodoWorklogList.asDouble("2.5"), 1e-9);
        assertEquals(3.0, TodoWorklogList.asDouble(3), 1e-9);
        assertNull(TodoWorklogList.asDouble("abc"));
        assertNull(TodoWorklogList.asDouble(null));
        assertNull(TodoWorklogList.text("   "));
        assertEquals("x", TodoWorklogList.text(" x "));
    }

    @Test
    void boardSupportHelpers() {
        assertEquals("PAY-12", BoardSupport.key("pay", 12));
        assertEquals("PAY-128", BoardSupport.key("pay", "128"));
        assertEquals(List.of("a", "b"), BoardSupport.tagsToList("a,b"));
        assertTrue(BoardSupport.tagsToList(null).isEmpty());
        assertEquals("a,b", BoardSupport.joinTags(List.of("a", "b")));
        assertTrue(BoardSupport.toBool(true));
        assertTrue(BoardSupport.toBool(1));
        assertFalse(BoardSupport.toBool("false"));
    }

    @Test
    void webhookTextHelper() {
        assertNull(WebhookList.text("   "));
        assertEquals("http://x", WebhookList.text(" http://x "));
    }

    @Test
    void toBoolAndNumbersNormalizeAllShapes() {
        assertFalse(BoardSupport.toBool(null));
        assertFalse(BoardSupport.toBool(0));
        assertTrue(BoardSupport.toBool("true"));
        // 无法判读的字符串按 false
        assertFalse(BoardSupport.toBool("nonsense"));
        assertEquals(3, BoardSupport.toIntOrNull(3));
        assertNull(BoardSupport.toIntOrNull("3"));
        assertEquals(9L, BoardSupport.toLongOrNull(9));
        assertEquals(-2L, BoardSupport.toLongOrNull("-2"));
        assertNull(BoardSupport.toLongOrNull("x"));
        assertNull(BoardSupport.toLongOrNull(null));
    }

    @Test
    void joinTagsAndColorWhitelist() {
        assertEquals("x", BoardSupport.joinTags("x"));
        assertNull(BoardSupport.joinTags(null));
        assertEquals("blue", BoardSupport.color("blue"));
        assertEquals("yellow", BoardSupport.color("not a color!"));
        assertEquals("yellow", BoardSupport.color(null));
        // 超长（>24）也回落
        assertEquals("yellow", BoardSupport.color("way-too-long-color-token-here"));
    }
}
