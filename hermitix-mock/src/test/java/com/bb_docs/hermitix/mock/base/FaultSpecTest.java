package com.bb_docs.hermitix.mock.server.base;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 故障注入规格单测（M05）：解析容错 / 确定性触发序列 / TCP 破坏变换。
 * 纯逻辑，无 Netty 依赖。
 */
class FaultSpecTest {

    // ===== 解析 =====

    @Test
    void 解析_全字段() {
        FaultSpec s = FaultSpec.fromConfig(Map.of(
            "every", 3,
            "http", Map.of("status", 503, "text", "down"),
            "tcp", Map.of("mode", "partial")), "t");
        assertNotNull(s);
        assertEquals("partial", s.tcpMode());
        assertEquals(503, s.httpCfg().get("status"));
    }

    @Test
    void 解析_every缺省为1_http节缺省null() {
        FaultSpec s = FaultSpec.fromConfig(Map.of("tcp", Map.of("mode", "disconnect")), "t");
        assertNotNull(s);
        assertEquals("disconnect", s.tcpMode());
        assertNull(s.httpCfg());
        assertTrue(s.shouldFire(), "every 缺省 = 1 = 每次触发");
    }

    @Test
    void 解析_非映射返回null() {
        assertNull(FaultSpec.fromConfig("not-a-map", "t"));
        assertNull(FaultSpec.fromConfig(null, "t"));
    }

    @Test
    void 解析_every非法整体禁用() {
        assertNull(FaultSpec.fromConfig(Map.of("every", "abc", "http", Map.of("status", 503)), "t"),
            "every 解析失败应整体禁用（fail-safe 到正常行为）");
    }

    @Test
    void 解析_无有效子节返回null() {
        assertNull(FaultSpec.fromConfig(Map.of("every", 2), "t"));
        assertNull(FaultSpec.fromConfig(Map.of("http", "bad", "tcp", "bad"), "t"));
    }

    @Test
    void 解析_tcpMode非法则该节忽略_http节保留() {
        FaultSpec s = FaultSpec.fromConfig(Map.of(
            "tcp", Map.of("mode", "nuke"),
            "http", Map.of("status", 500)), "t");
        assertNotNull(s);
        assertNull(s.tcpMode(), "非法 mode 应被忽略");
        assertNotNull(s.httpCfg());
    }

    // ===== 触发判定（确定性） =====

    @Test
    void 触发_every1恒真_every2交替_every0禁用() {
        FaultSpec every1 = FaultSpec.fromConfig(Map.of("http", Map.of("status", 503)), "t");
        for (int i = 0; i < 5; i++) {
            assertTrue(every1.shouldFire(), "every=1 应每次触发");
        }

        FaultSpec every2 = FaultSpec.fromConfig(Map.of("every", 2, "http", Map.of("status", 503)), "t");
        assertFalse(every2.shouldFire(), "第 1 次不触发");
        assertTrue(every2.shouldFire(), "第 2 次触发");
        assertFalse(every2.shouldFire(), "第 3 次不触发");
        assertTrue(every2.shouldFire(), "第 4 次触发");

        FaultSpec every0 = FaultSpec.fromConfig(Map.of("every", 0, "http", Map.of("status", 503)), "t");
        for (int i = 0; i < 3; i++) {
            assertFalse(every0.shouldFire(), "every<=0 应禁用");
        }
    }

    // ===== TCP 破坏变换 =====

    @Test
    void 破坏_garbage等长且确定() {
        FaultSpec s = FaultSpec.fromConfig(Map.of("tcp", Map.of("mode", "garbage")), "t");
        byte[] normal = {1, 2, 3, 4, 5, 6, 7, 8};
        byte[] junk = s.applyTcpBreak(normal);
        assertEquals(normal.length, junk.length, "脏字节应等长（长度对、内容坏）");
        assertEquals((byte) (0xDE ^ 0), junk[0]);
        assertEquals((byte) (0xDE ^ 7), junk[7]);
        assertArrayEquals(junk, s.applyTcpBreak(normal), "同一输入应得同一输出（可复现）");
    }

    @Test
    void 破坏_partial只回前半() {
        FaultSpec s = FaultSpec.fromConfig(Map.of("tcp", Map.of("mode", "partial")), "t");
        byte[] normal = {1, 2, 3, 4, 5, 6, 7, 8};
        byte[] half = s.applyTcpBreak(normal);
        assertEquals(4, half.length);
        assertArrayEquals(new byte[]{1, 2, 3, 4}, half);
        assertEquals(0, s.applyTcpBreak(new byte[0]).length, "空载荷半包仍为空");
    }

    @Test
    void 破坏_未知模式与null入参原样返回() {
        FaultSpec s = FaultSpec.fromConfig(Map.of("tcp", Map.of("mode", "disconnect")), "t");
        byte[] normal = {9, 9};
        assertArrayEquals(normal, s.applyTcpBreak(normal), "disconnect 不走破坏变换（在提交前断连）");
        assertEquals(0, s.applyTcpBreak(null).length);
    }
}
