package com.bb_docs.hermitix.mock.server.war;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * war 端口分配策略（《挡板运行时/05》§5 此前标记的测试缺口）：
 * 配置优先 / 已分配复用 / basePort 自增跳占用/跳保留，全部**脱开 Tomcat** 单测。
 */
class WarPortAllocatorTest {

    /** 无占用、无配置的常见情形。 */
    private static WarPortAllocator alloc(int basePort, Map<String, Integer> cfg) {
        return new WarPortAllocator(basePort, cfg);
    }

    @Test
    @DisplayName("无配置：从 basePort 顺序自增")
    void basePortSequence() {
        WarPortAllocator a = alloc(18000, Map.of());
        assertEquals(18000, a.resolve("a", p -> false));
        assertEquals(18001, a.resolve("b", p -> false));
        assertEquals(18002, a.resolve("c", p -> false));
    }

    @Test
    @DisplayName("配置端口优先（>0 时直接采用）")
    void configuredWins() {
        WarPortAllocator a = alloc(18000, Map.of("svc", 19000));
        assertEquals(19000, a.resolve("svc", p -> false), "配置端口应优先于自增");
        // 配置端口不进「已分配表」（它不是我们分配的）
        assertFalse(a.assignedNames().contains("svc"));
    }

    @Test
    @DisplayName("配置为非正数：忽略，回落自增")
    void configuredNonPositiveIgnored() {
        WarPortAllocator a = alloc(18000, Map.of("svc", 0, "b", -1));
        assertEquals(18000, a.resolve("svc", p -> false));
        assertEquals(18001, a.resolve("b", p -> false));
    }

    @Test
    @DisplayName("同一 war 重复解析：复用已分配端口（端口随 war 名稳定，不随热加载漂移）")
    void stableReuse() {
        WarPortAllocator a = alloc(18000, Map.of());
        int first = a.resolve("a", p -> false);
        // 即便此刻该端口「被占用」（复用发生在占用判断之前），也应原样返回，不再自增
        int again = a.resolve("a", p -> true);
        assertEquals(first, again, "重复解析必须复用，否则热加载后客户端连不上");
        assertEquals(18000, first);
    }

    @Test
    @DisplayName("自增时跳过被运行实例占用的端口")
    void skipsInUse() {
        WarPortAllocator a = alloc(18000, Map.of());
        int got = a.resolve("a", p -> p == 18000);   // 18000 被占用
        assertEquals(18001, got, "应跳过被占用的 18000");
    }

    @Test
    @DisplayName("自增时跳过「配置里留给别的 war」的端口")
    void skipsConfiguredReserved() {
        // 18000 已在配置里留给别的 war；自动分配的应先跳过它，避免抢走
        WarPortAllocator a = alloc(18000, Map.of("other", 18000));
        assertEquals(18001, a.resolve("a", p -> false));
    }

    @Test
    @DisplayName("释放后重新分配：游标已前进，不回收旧槽（自动避开刚失败的端口）")
    void releaseAllowsNewSlot() {
        WarPortAllocator a = alloc(18000, Map.of());
        assertEquals(18000, a.resolve("a", p -> false));
        a.release("a");                                  // 模拟部署失败
        assertEquals(18001, a.resolve("a", p -> false), "重新分配应拿到新槽，不复用 18000");
    }

    @Test
    @DisplayName("assignedNames：反映自动分配的 war（供热加载跟踪「消失的 war」）")
    void assignedNamesTracked() {
        WarPortAllocator a = alloc(18000, Map.of());
        a.resolve("a", p -> false);
        a.resolve("b", p -> false);
        assertEquals(java.util.Set.of("a", "b"), a.assignedNames());
        a.release("a");
        assertEquals(java.util.Set.of("b"), a.assignedNames());
    }
}
