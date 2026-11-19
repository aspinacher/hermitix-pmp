package com.bb_docs.hermitix.orbit.agent;

import org.apache.jmeter.reporters.ResultCollector;
import org.apache.jmeter.samplers.SampleEvent;
import org.apache.jmeter.samplers.SampleSaveConfiguration;

import java.nio.file.Path;

/**
 * 结果收集器：把每个取样结果追加写进 result.jtl（CSV 格式）。
 *
 * <p>用 JMeter 自带的 {@link ResultCollector}：它已经处理好了 CSV 列头、转义、
 * 文件句柄与线程安全，我们只指定输出文件与保存配置。聚合（算分位数、
 * 逐取样统计）跑完由 {@link JtlAggregator} 对文件做一遍——**写侧零计算**，
 * 引擎跑多久都不给取样路径添开销。</p>
 */
final class ResultCollectorHook {

    private final ResultCollector collector;

    ResultCollectorHook(Path jtlPath) {
        collector = new ResultCollector() {
            @Override
            public void sampleOccurred(SampleEvent event) {
                // 只写文件：不往控制台/stdout 渲染（父类写文件，这里只覆写留扩展点）
                super.sampleOccurred(event);
            }
        };
        collector.setFilename(jtlPath.toAbsolutePath().toString());
        // 保存配置取 jmeter.save.* 的静态值；**显式开线程计数**（JTL 带 allThreads 列）——
        // 趋势图的「用户数（活跃线程）」用它（外部引擎由 JMeterInstall 的 -J 同口径打开）
        SampleSaveConfiguration config = SampleSaveConfiguration.staticConfig();
        config.setThreadCounts(true);
        collector.setSaveConfig(config);
    }

    /** 挂进测试树的收集器实例 */
    org.apache.jmeter.reporters.ResultCollector collector() {
        return collector;
    }
}
