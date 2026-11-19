package com.bb_docs.hermitix.orbit.agent.sink;

import org.apache.jmeter.config.Arguments;
import org.apache.jmeter.samplers.SampleResult;
import org.apache.jmeter.visualizers.backend.BackendListenerClient;
import org.apache.jmeter.visualizers.backend.BackendListenerContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * **自定义 JMeter 后端监听器实现类**：把压测样本**实时**写到外部数据源（MySQL / MQ / InfluxDB），
 * 目标**表结构可配置**。
 *
 * <p>这是标准的 JMeter 后端监听器（{@code org.apache.jmeter.visualizers.backend.BackendListenerClient}）：
 * 在 JMeter 里由 `BackendListener` 元件按类名装配（见 `services/jmeter-plugin/README`——把本包打成的
 * `hermitix-orbit-jmeter-plugin.jar` 放进 `<JMETER_HOME>/lib/ext/` 即可，GUI 的 classname 下拉就会出现它），
 * 或由执行机在测试树里挂 `BackendSinkListener` 驱动。**取样的热路径上不做重活**——只把结果归一化成
 * {@link SampleRecord} 交给 {@link SampleWriter}，批量阈值到了才落库 / 发送。</p>
 *
 * <p>参数（JMeter 里是 BackendListener 的 arguments，平台侧是场景「高级配置 › 结果输出」）：
 * {@code sinkType} / {@code endpoint} / {@code target} / {@code username} / {@code secret} /
 * {@code table} / {@code columns} / {@code batchSize}，含义见 {@link SampleWriterFactory}；
 * {@code executionId} 用于在外部库里区分多轮压测。</p>
 *
 * <p>**容错**：写出失败不打断压测（后端监听器跑在取样线程上）——记日志并跳过本批，
 * 让执行正常结束；写不写得进去是「旁路」，压测本身不能因此挂掉。</p>
 *
 * <p><b>Java 8 兼容</b>（源码限用 Java 8 语法 / API）：好把本包打成插件 jar 塞进任意 JMeter
 * （含跑在 JDK 8 上的 JMeter）；故用 {@link java.util.logging.Logger} 而非 Java 9 的 System.Logger。</p>
 */
public class HermitixBackendListenerClient implements BackendListenerClient {

    private static final Logger LOG = Logger.getLogger(HermitixBackendListenerClient.class.getName());

    /** 默认参数（JMeter GUI 里新建 BackendListener 时的初值）。 */
    private final Map<String, String> defaults = defaultParameters();

    private SampleWriter writer;
    private long executionId;

    private static Map<String, String> defaultParameters() {
        Map<String, String> values = new LinkedHashMap<String, String>();
        values.put("sinkType", "MYSQL");
        values.put("endpoint", "jdbc:mysql://127.0.0.1:3306/hermitix-orbit");
        values.put("target", "");
        values.put("username", "hermitix-orbit");
        values.put("secret", "");
        values.put("table", "perf_sample");
        values.put("columns", SchemaMapping.DEFAULT_SPEC);
        values.put("batchSize", "100");
        values.put("executionId", "0");
        return values;
    }

    @Override
    public void setupTest(BackendListenerContext context) throws Exception {
        Map<String, String> config = new LinkedHashMap<String, String>();
        for (String key : defaults.keySet()) {
            config.put(key, context.getParameter(key, defaults.get(key)));
        }
        this.executionId = parseLong(config.get("executionId"));
        this.writer = SampleWriterFactory.create(config);
        this.writer.open();
        LOG.info("结果输出已就绪：" + config.get("sinkType") + " → " + config.get("endpoint"));
    }

    @Override
    public void handleSampleResults(List<SampleResult> sampleResults, BackendListenerContext context) {
        if (writer == null || sampleResults == null || sampleResults.isEmpty()) {
            return;
        }
        List<SampleRecord> records = new ArrayList<SampleRecord>(sampleResults.size());
        for (SampleResult result : sampleResults) {
            records.add(toRecord(result));
        }
        try {
            writer.write(records);
        } catch (Exception failure) {
            // 旁路写出失败：记一条日志，压测继续（不抛出，免得掀了取样线程）
            LOG.log(Level.WARNING, "结果写出失败（忽略本批，压测继续）：" + failure);
        }
    }

    @Override
    public void teardownTest(BackendListenerContext context) {
        if (writer == null) {
            return;
        }
        try {
            writer.close();
        } catch (Exception failure) {
            LOG.log(Level.WARNING, "结果输出收尾失败：" + failure);
        } finally {
            writer = null;
        }
    }

    @Override
    public Arguments getDefaultParameters() {
        Arguments arguments = new Arguments();
        for (Map.Entry<String, String> entry : defaults.entrySet()) {
            arguments.addArgument(entry.getKey(), entry.getValue());
        }
        return arguments;
    }

    /** JMeter 的 {@code SampleResult} → 中性的 {@link SampleRecord}。 */
    private SampleRecord toRecord(SampleResult result) {
        SampleRecord record = new SampleRecord();
        record.timeMillis = result.getStartTime() > 0 ? result.getStartTime() : System.currentTimeMillis();
        record.label = safe(result.getSampleLabel());
        record.elapsedMs = result.getTime();
        record.latencyMs = result.getLatency();
        record.connectMs = result.getConnectTime();
        record.responseCode = safe(result.getResponseCode());
        record.success = result.isSuccessful();
        record.threadName = safe(result.getThreadName());
        record.bytes = result.getBytes();
        record.sentBytes = result.getSentBytes();
        record.url = safe(result.getUrlAsString());
        record.failureMessage = result.isSuccessful() ? "" : safe(result.getResponseMessage());
        record.executionId = executionId;
        return record;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static long parseLong(String text) {
        try {
            return text == null || text.trim().isEmpty() ? 0 : Long.parseLong(text.trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }
}
