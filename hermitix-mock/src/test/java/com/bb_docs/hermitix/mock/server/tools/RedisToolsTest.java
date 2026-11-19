package com.bb_docs.hermitix.mock.server.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * RedisTools 的参数校验与池缓存行为（不连真实 Redis——池惰性建，构造即返回）。
 */
class RedisToolsTest {

    @Test
    @DisplayName("host 空/空白 → 明确报错")
    void blankHostRejected() {
        var t = new RedisTools();
        assertThrows(IllegalArgumentException.class, () -> t.at(null, 6379));
        assertThrows(IllegalArgumentException.class, () -> t.at("  ", 6379));
    }

    @Test
    @DisplayName("port 非法（0/负数/65536）→ 明确报错")
    void invalidPortRejected() {
        var t = new RedisTools();
        assertThrows(IllegalArgumentException.class, () -> t.at("127.0.0.1", 0));
        assertThrows(IllegalArgumentException.class, () -> t.at("127.0.0.1", -1));
        assertThrows(IllegalArgumentException.class, () -> t.at("127.0.0.1", 65536));
    }

    @Test
    @DisplayName("at(host:port) 解析：缺端口用 6379；池按 host:port 缓存")
    void hostPortParsingAndPoolCaching() {
        var t = new RedisTools();
        t.at("127.0.0.1:6380");
        t.at("127.0.0.1");   // 无端口 → 6379
        t.at("127.0.0.1:6380");   // 同址复用同池
        assertEquals(2, t.poolCount(), "同 host:port 应复用池,不同端口各一池");
    }

    @Test
    @DisplayName("带口令与库号取句柄：池按 host:port:pwd:db 缓存（空口令回落 db 口径）")
    void passwordAndDatabaseOverloads() {
        var t = new RedisTools();
        t.at("127.0.0.1", 6379, "secret", 3);        // 带鉴权
        t.at("127.0.0.1", 6379, "secret", 3);        // 同钥复用
        t.at("127.0.0.1", 6379, null, 5);            // 空口令 → 回落 db 口径
        t.at("127.0.0.1", 6379, "", 5);              // 空白口令同样回落
        t.at("127.0.0.1", 6379, 5);                  // 仅库号
        assertEquals(2, t.poolCount(),
            "pwd+db 一把键;空口令回落 db 口径与仅库号重载共享 host:port:db5(同身份同池,去重是特性)");
    }

    @Test
    @DisplayName("at(hostPort) 的 null/空白回落 defaultLocal;端口周边空格容忍")
    void hostPortEdgeCases() {
        var t = new RedisTools();
        t.at((String) null);
        t.at("   ");
        assertEquals(1, t.poolCount(), "null/空白 hostPort 均回落本机 6379");
        t.at(" 127.0.0.1 : 6381 ");                  // 空格容忍
        assertEquals(2, t.poolCount(), "空格应被 trim,6381 独立成池");
    }

    @Test
    @DisplayName("defaultLocal 指向 127.0.0.1:6379")
    void defaultLocal() {
        var t = new RedisTools();
        assertNotNull(t.defaultLocal());
        assertEquals(1, t.poolCount());
    }

    @Test
    @DisplayName("close 后池清空（可继续复用实例）")
    void closeClearsPools() {
        var t = new RedisTools();
        t.at("127.0.0.1", 6379);
        assertEquals(1, t.poolCount());
        t.close();
        assertEquals(0, t.poolCount(), "close 后池应清空");
    }
}