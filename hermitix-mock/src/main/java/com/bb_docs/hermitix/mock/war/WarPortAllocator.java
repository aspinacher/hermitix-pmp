package com.bb_docs.hermitix.mock.server.war;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

/**
 * war 端口分配策略（从 {@link EmbeddedWarRunner} 抽出，便于独立单测——《挡板运行时/05》§5 的测试缺口）。
 *
 * <p>优先级：① **配置端口**（{@code ports.{war}} 且 &gt; 0）② 该 war **已分配过**的端口
 * （热加载复用：端口随 war 名稳定，否则每次重载换端口、客户端 connection refused）
 * ③ 从 {@code basePort} 起**自增**，跳过：被运行实例占用 / 已分配给别的 war / 配置里留给别的 war 的端口。
 *
 * <p>「是否被占用」由调用方经 {@code inUse} 谓词注入（本类不持有 Tomcat/实例状态），因此可脱开 Tomcat 单测。
 */
final class WarPortAllocator {

    private final Map<String, Integer> configuredPorts;
    private final AtomicInteger nextPort;
    /** war 名 -> 已分配端口（进程内稳定）。 */
    private final Map<String, Integer> assigned = new ConcurrentHashMap<>();

    WarPortAllocator(int basePort, Map<String, Integer> configuredPorts) {
        this.configuredPorts = configuredPorts != null ? configuredPorts : Map.of();
        this.nextPort = new AtomicInteger(basePort);
    }

    /**
     * 解析 {@code name} 的端口。
     *
     * @param inUse 判断某端口是否被**运行中的实例**占用（自增值须跳过它）
     */
    int resolve(String name, IntPredicate inUse) {
        Integer configured = configuredPorts.get(name);
        if (configured != null && configured > 0) {
            return configured;
        }
        Integer existing = assigned.get(name);
        if (existing != null) {
            return existing;
        }
        int candidate = nextPort.getAndIncrement();
        while (inUse.test(candidate)
            || assigned.containsValue(candidate)          // 防御：自增值理论上不回退，保留以防将来支持端口回收
            || configuredPorts.containsValue(candidate)) { // 避开「配置里留给别的 war」的端口
            candidate = nextPort.getAndIncrement();
        }
        assigned.put(name, candidate);
        return candidate;
    }

    /**
     * 释放 {@code name} 的分配（**部署失败**时调用）：下次重新分配。
     * 注意自增游标**已前进**、不回收旧端口槽——下次会拿到新值，从而自动避开刚失败的端口。
     */
    void release(String name) {
        assigned.remove(name);
    }

    /** 已分配端口的 war 名集合（热加载跟踪「消失的 war」用）。 */
    Set<String> assignedNames() {
        return assigned.keySet();
    }
}
