package com.bb_docs.hermitix.orbit.agent;

import com.bb_docs.hermitix.orbit.agent.sink.HermitixBackendListenerClient;
import org.apache.jmeter.config.Arguments;
import org.apache.jmeter.samplers.SampleEvent;
import org.apache.jmeter.samplers.SampleListener;
import org.apache.jmeter.samplers.SampleResult;
import org.apache.jmeter.testelement.AbstractTestElement;
import org.apache.jmeter.visualizers.backend.BackendListenerClient;
import org.apache.jmeter.visualizers.backend.BackendListenerContext;

import java.util.Collections;
import java.util.Map;

/**
 * 把 {@link HermitixBackendListenerClient} **挂进测试树**的取样监听元件。
 *
 * <p>JMeter 自带的 `BackendListener` 元件（GUI 里那个）内部就是这样：它是个 {@link SampleListener}，
 * 每个取样回调里转交给一个 {@code BackendListenerClient}。这里照搬这套——执行机在树里加本元件，
 * JMeter 便会像通知 {@link ResultCollectorHook} 那样通知我们（见 {@link ResultCollectorHook} 的同一位置挂法），
 * **不必改 .jmx、也不依赖 GUI 元件**。</p>
 *
 * <p>只在**配置了结果输出**（`task.resultSink` 非空）时才挂；没配就完全不加，取样路径零开销。</p>
 */
final class BackendSinkListener extends AbstractTestElement implements SampleListener {

    private final transient BackendListenerClient client = new HermitixBackendListenerClient();
    private final transient BackendListenerContext context;

    BackendSinkListener(Map<String, String> parameters) throws Exception {
        this.context = new BackendListenerContext(toArguments(parameters));
        client.setupTest(context);
    }

    @Override
    public void sampleOccurred(SampleEvent event) {
        SampleResult result = event.getResult();
        if (result != null) {
            client.handleSampleResults(Collections.singletonList(result), context);
        }
    }

    @Override
    public void sampleStarted(SampleEvent event) {
        /* 不需处理 */
    }

    @Override
    public void sampleStopped(SampleEvent event) {
        /* 不需处理 */
    }

    /** 执行结束：冲干净缓冲并释放连接。 */
    void close() throws Exception {
        client.teardownTest(context);
    }

    /** 配置 map → JMeter 的 {@link Arguments}（BackendListenerClient 从这里读参数）。 */
    private static Arguments toArguments(Map<String, String> parameters) {
        Arguments arguments = new Arguments();
        parameters.forEach(arguments::addArgument);
        return arguments;
    }
}
