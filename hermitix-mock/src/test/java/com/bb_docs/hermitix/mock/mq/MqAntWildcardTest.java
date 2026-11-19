package com.bb_docs.hermitix.mock.server.mq;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * MQ 订阅 destination 的 **Ant 通配匹配**单元守卫（M-1）。
 *
 * <p>《挡板运行时/03》承诺 `*` 单段 / `**` 跨段 / `?` 单字符三档，并规定
 * 「SEND 只走精确匹配」——即通配只影响订阅侧投递，不影响路由查找。
 *
 * <p>为什么单独立类：`*` 与 `**` 在 {@code MqIntegrationTest} 有端到端覆盖，
 * 但 `?` 分支（`segMatch` 的 `case '?'`）此前**零用例**——覆盖率数据里它是
 * `MqServerHandler` 少数几条"非异常处理"的未覆盖行。
 * 这里直接测包内可见的 {@code antMatch}，比端到端 STOMP 会话短得多。
 */
class MqAntWildcardTest {

    // ===== `*` 匹配段内任意字符（不含 `/`）=====

    @Test
    @DisplayName("* 匹配段内任意字符，但不跨 `/`")
    void starMatchesWithinSegment() {
        assertTrue(MqServerHandler.antMatch("/queue/*", "/queue/hdr"));
        assertTrue(MqServerHandler.antMatch("/queue/*", "/queue/a"));
        assertFalse(MqServerHandler.antMatch("/queue/*", "/queue/deep/hdr"),
            "* 不得跨段——那是 ** 的职责");
    }

    // ===== `**` 跨段 =====

    @Test
    @DisplayName("** 跨段匹配余下全部层级")
    void doubleStarCrossesSegments() {
        assertTrue(MqServerHandler.antMatch("/queue/**", "/queue/hdr"));
        assertTrue(MqServerHandler.antMatch("/queue/**", "/queue/deep/hdr"));
        assertTrue(MqServerHandler.antMatch("/**", "/queue/hdr"), "** 在中间也应能吃掉多段");
    }

    // ===== `?` 恰好一个字符 =====

    @Test
    @DisplayName("? 恰好匹配一个字符（命中 abc/axc，不匹配 ac/abcd）")
    void questionMarkMatchesExactlyOneChar() {
        assertTrue(MqServerHandler.antMatch("/queue/a?c", "/queue/abc"));
        assertTrue(MqServerHandler.antMatch("/queue/a?c", "/queue/axc"));
        assertFalse(MqServerHandler.antMatch("/queue/a?c", "/queue/ac"),
            "? 必须吃掉一个字符，不能匹配空");
        assertFalse(MqServerHandler.antMatch("/queue/a?c", "/queue/abbc"),
            "? 只能匹配一个字符，不能多");
        assertFalse(MqServerHandler.antMatch("/queue/a?c", "/queue/a/c"),
            "? 不跨段");
    }

    @Test
    @DisplayName("? 与 * 可在同一模式里组合")
    void questionMarkCombinesWithStar() {
        assertTrue(MqServerHandler.antMatch("/queue/?*", "/queue/ab"),
            "? 吃一个 + * 吃剩余");
        assertFalse(MqServerHandler.antMatch("/queue/?*", "/queue/"),
            "? 仍要吃掉一个字符");
    }

    // ===== 精确匹配 =====

    @Test
    @DisplayName("无通配的模式走精确相等")
    void exactMatchWhenNoWildcard() {
        assertTrue(MqServerHandler.antMatch("/queue/hdr", "/queue/hdr"));
        assertFalse(MqServerHandler.antMatch("/queue/hdr", "/queue/hdr2"));
        assertFalse(MqServerHandler.antMatch("/queue/hdr", "/queue/other"));
    }
}
