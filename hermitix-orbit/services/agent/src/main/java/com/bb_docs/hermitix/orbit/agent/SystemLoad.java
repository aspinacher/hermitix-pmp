package com.bb_docs.hermitix.orbit.agent;

import com.sun.management.OperatingSystemMXBean;

import java.lang.management.ManagementFactory;

/**
 * 执行机**资源采样**（V2-3）：机器 CPU 负载与**物理内存使用率**，均为 **0–1 的比例**
 * （平台/前端按 `Math.round(value * 100)%` 显示）。
 *
 * <p>用 {@link com.sun.management.OperatingSystemMXBean}（`jdk.management` 模块——classpath 应用默认可见）。
 * 底层平台取不到（返回负值 / NaN / 不支持）时**一律返回 0**（与旧占位一致，界面显示 0%），
 * 且不抛异常——**心跳是「证明活着」的低成本写，不该因为采不到资源而中断**。</p>
 */
final class SystemLoad {

    private SystemLoad() {
    }

    /** 机器 CPU 负载（0–1，近期均值）；取不到返回 0。 */
    static double cpuUsage() {
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean bean) {
                double load = bean.getCpuLoad();
                return (Double.isNaN(load) || load < 0) ? 0 : Math.min(1, load);
            }
        } catch (RuntimeException ignored) {
            // 个别平台 / 沙箱不给系统负载——按 0 处理，别拖垮心跳
        }
        return 0;
    }

    /** 物理内存使用率（0–1）；取不到返回 0。 */
    static double memoryUsage() {
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof OperatingSystemMXBean bean) {
                long total = bean.getTotalMemorySize();
                long free = bean.getFreeMemorySize();
                if (total > 0 && free >= 0) {
                    return Math.min(1, (double) (total - free) / total);
                }
            }
        } catch (RuntimeException ignored) {
            // 同上
        }
        return 0;
    }
}
