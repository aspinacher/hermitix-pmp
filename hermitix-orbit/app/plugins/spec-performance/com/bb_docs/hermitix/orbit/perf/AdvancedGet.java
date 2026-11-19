package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

/**
 * 读取场景的**高级配置**（`GET .../scenarios/{id}/advanced`，需 `scenario:view`）。
 *
 * <p>对应场景编辑页「高级配置」页签（界面参照 MeterSphere）的全部内容：</p>
 * <pre>
 * { settings:   { connectTimeoutMs, responseTimeoutMs, aggregateSec, responseCodes, logLevel },
 *   domains:    [ { domain, ip, enabled } ],
 *   csvDataSets:[ { fileId, filename, split, includeHeader, enabled } ],
 *   variables:  { ENV: [ { name, value, enabled } ], JMETER: [...], SYSTEM: [...] } }
 * </pre>
 *
 * <p>`csvDataSets` **按场景里已上传的参数化文件（kind=DATA）逐行给出**——即使还没配置过，
 * 也返回带默认值的行，前端才能"传了文件就能勾分割/表头"。</p>
 */
public class AdvancedGet implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("settings", settings(ctx, scenarioId));
        result.put("domains", ctx.db.list(
                ctx.sql("spec-performance.domain.list"),
                Arrays.asList(scenarioId)));
        result.put("csvDataSets", csvDataSets(ctx, scenarioId));
        result.put("variables", variables(ctx, scenarioId));
        result.put("resultSink", resultSink(ctx, scenarioId));
        result.put("engine", engine(ctx, scenarioId));
        return ctx.ok(result);
    }

    /**
     * 执行引擎版本选择：JMeter / JDK 的**安装目录名**（留空 = 用执行机默认）。
     *
     * <p><b>S-222**：一并带出 {@code jmeterPackId} / {@code jdkPackId}
     * ——前端据此知道「这个场景选的是哪个已登记的安装包」，可以在下拉里回显。</p>
     */
    private static Map<String, Object> engine(ScriptContext ctx, long scenarioId) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.engine.get"),
                Arrays.asList(scenarioId));
        Map<String, Object> engine = new LinkedHashMap<>();
        engine.put("jmeter", row == null ? "" : PerfSupport.text(row.get("jmeter"), ""));
        engine.put("jdk", row == null ? "" : PerfSupport.text(row.get("jdk"), ""));
        engine.put("jmeterPackId", row == null ? null : row.get("jmeterPackId"));
        engine.put("jdkPackId", row == null ? null : row.get("jdkPackId"));
        return engine;
    }

    /** 结果输出（自定义 JMeter 后端监听器）默认字段映射：与执行机 `SchemaMapping` 的默认一致。 */
    static final String DEFAULT_COLUMNS =
            "time:ts,label:label,elapsed:elapsed,responseCode:response_code,success:success,"
                    + "thread:thread_name,bytes:bytes,latency:latency,url:url,executionId:execution_id";

    /**
     * **结果输出**配置（一个场景一行）：把压测样本实时写到 MySQL / MQ / InfluxDB，表结构可配置。
     * 没配过就给默认值（未启用、MySQL、默认字段映射），前端开箱即用。**口令回显脱敏**（`******`）。
     */
    private static Map<String, Object> resultSink(ScriptContext ctx, long scenarioId) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.resultSink.get"),
                Arrays.asList(scenarioId));
        Map<String, Object> sink = new LinkedHashMap<>();
        sink.put("enabled", row != null && Integer.valueOf(1).equals(row.get("enabled")));
        sink.put("sinkType", row == null || row.get("sinkType") == null ? "MYSQL" : row.get("sinkType"));
        sink.put("endpoint", row == null ? null : row.get("endpoint"));
        sink.put("target", row == null ? null : row.get("target"));
        sink.put("username", row == null ? null : row.get("username"));
        Object secret = row == null ? null : row.get("secret");
        String stored = secret == null ? null : String.valueOf(secret);
        // 口令外置（TD-4）：库里只有 `env:名字` 引用时应回显**变量名**，不当成口令掩码
        sink.put("secretEnv", SinkSecret.isRef(stored) ? SinkSecret.envName(stored) : null);
        sink.put("secret", stored == null || stored.isEmpty() || SinkSecret.isRef(stored) ? "" : "******");
        sink.put("table", row == null || row.get("tableName") == null ? "perf_sample" : row.get("tableName"));
        sink.put("columns", row == null || row.get("columnsSpec") == null
                ? DEFAULT_COLUMNS : row.get("columnsSpec"));
        sink.put("batchSize", row == null || row.get("batchSize") == null ? 100 : row.get("batchSize"));
        return sink;
    }

    /** 超时与响应码：没有记录时给默认值（前端开箱即用）。 */
    private static Map<String, Object> settings(ScriptContext ctx, long scenarioId) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.advanced.get"),
                Arrays.asList(scenarioId));
        Map<String, Object> settings = new LinkedHashMap<>();
        settings.put("connectTimeoutMs", row == null || row.get("connectTimeoutMs") == null
                ? 10000 : row.get("connectTimeoutMs"));
        settings.put("responseTimeoutMs", row == null || row.get("responseTimeoutMs") == null
                ? 10000 : row.get("responseTimeoutMs"));
        settings.put("aggregateSec", row == null || row.get("aggregateSec") == null
                ? PerfSupport.configInt(ctx, PerfSupport.AGGREGATE_SEC_KEY, PerfSupport.DEFAULT_AGGREGATE_SEC)
                : row.get("aggregateSec"));
        settings.put("responseCodes", row == null ? null : row.get("responseCodes"));
        // **本场景覆盖的能力集**（S-234 P4 / S-229 ②）：**空数组 = 继承引擎默认**。
        // 库里存逗号分隔文本 ⇒ 这里转成数组给前端（前端要按「勾选哪些」渲染）。
        settings.put("capOverrides", row == null ? List.of()
                : PerfSupport.texts(row.get("capOverrides")));
        // S-108 余·通用块扩展列：非标准通用块字段（commandLine/configFileIds/portMappings）JSON 合入
        // 坏 JSON 不炸接口——通用块回落缺省（与 saveSettings 的空对象存 NULL 对称）。
        Object extraRaw = row == null ? null : row.get("advancedExtra");
        if (extraRaw instanceof String text && !text.isBlank()) {
            try {
                Map<String, Object> extra = JSON.readValue(text, Map.class);
                settings.putAll(extra);
            } catch (RuntimeException ignored) {
            }
        }
        // 执行**日志级别**（单独一张扩展表）：没配过就回落**平台默认**（`perf.log.level`，缺省 ERROR）
        Map<String, Object> logRow = ctx.db.one(
                ctx.sql("spec-performance.log.get"), Arrays.asList(scenarioId));
        String defaultLevel = PerfSupport.defaultLogLevel(ctx);
        settings.put("logLevel", logRow == null ? defaultLevel
                : PerfSupport.logLevel(logRow.get("logLevel"), defaultLevel));
        return settings;
    }

    /** CSVDataSet：以场景的参数化文件为基准左连配置（未配置的行给默认值）。 */
    private static List<Map<String, Object>> csvDataSets(ScriptContext ctx, long scenarioId) {
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("spec-performance.csvDataset.list"),
                Arrays.asList(scenarioId));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>(row);
            item.put("split", Integer.valueOf(1).equals(row.get("split")));
            item.put("includeHeader", Integer.valueOf(1).equals(row.get("includeHeader")));
            result.add(item);
        }
        return result;
    }

    /** 变量：按三类分组返回（自定义变量 / JMeter Properties / System Properties）。 */
    private static Map<String, Object> variables(ScriptContext ctx, long scenarioId) {
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("spec-performance.variable.list"),
                Arrays.asList(scenarioId));
        Map<String, Object> grouped = new LinkedHashMap<>();
        for (String kind : List.of("ENV", "JMETER", "SYSTEM")) {
            grouped.put(kind, new ArrayList<Map<String, Object>>());
        }
        for (Map<String, Object> row : rows) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> bucket =
                    (List<Map<String, Object>>) grouped.get(String.valueOf(row.get("kind")));
            if (bucket == null) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("name", row.get("name"));
            item.put("value", row.get("value"));
            item.put("enabled", !Integer.valueOf(0).equals(row.get("enabled")));
            bucket.add(item);
        }
        return grouped;
    }
}
