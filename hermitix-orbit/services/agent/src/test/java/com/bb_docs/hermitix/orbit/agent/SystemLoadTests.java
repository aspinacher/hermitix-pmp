package com.bb_docs.hermitix.orbit.agent;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 执行机资源采样（{@link SystemLoad}，V2-3）的单测：CPU / 内存使用率都落在 **0–1** 且不抛异常。
 *
 * <p>真值随机器负载浮动，这里只断言**值域与健壮性**（取不到要回落 0，而不是抛异常拖垮心跳）——
 * 不 mock 系统 API。</p>
 */
class SystemLoadTests {

    @Test
    void cpu使用率落在0到1之间() {
        double cpu = SystemLoad.cpuUsage();
        assertTrue(cpu >= 0 && cpu <= 1, "CPU 使用率应在 0–1，实际：" + cpu);
    }

    @Test
    void 内存使用率落在0到1之间() {
        double memory = SystemLoad.memoryUsage();
        assertTrue(memory >= 0 && memory <= 1, "内存使用率应在 0–1，实际：" + memory);
    }
}
