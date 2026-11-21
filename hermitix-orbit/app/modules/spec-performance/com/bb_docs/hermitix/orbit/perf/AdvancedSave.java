package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

/**
 * 保存场景的**高级配置**（`PUT .../scenarios/{id}/advanced`，需 `scenario:manage`）。
 *
 * <p>**整体替换**（与「压力配置」同风格）：请求体与 {@link AdvancedGet} 的返回同形，
 * 页面点「保存」时把整片配置一次写库——各区块先清后写，前端可以在本地随意增删行。</p>
 *
 * <p>取值范围做了收口：`csvDataSets` 里不属于本场景的文件会被忽略（避免越权写入别场景的行）；
 * 变量 `kind` 只认 `ENV`（自定义变量）/ `JMETER`（JMeter Properties）/ `SYSTEM`（System Properties）；
 * `settings.logLevel` 只认 JMeter 的日志级别（OFF/FATAL/ERROR/WARN/INFO/DEBUG/TRACE/ALL），
 * 其余回落 `ERROR`。</p>
 */
public class AdvancedSave implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final List<String> VARIABLE_KINDS = List.of("ENV", "JMETER", "SYSTEM");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        if (ctx.db.one(ctx.sql("spec-performance.scenario.idExists"),
                Arrays.asList(scenarioId, projectId, workType)) == null) {
            return ctx.error(1004, "场景不存在");
        }

        Map<String, Object> body = ctx.request.body();
        String now = ctx.now();

        // **能力块覆盖**（S-234 P4 / S-229 ②）从 `settings` 里取——
        // 前端把它放在 `settings.capOverrides`（与超时/响应码同一层）。
        saveSettings(ctx, scenarioId, body.get("settings"), now);
        saveLogLevel(ctx, scenarioId, mapOf(body.get("settings")).get("logLevel"), now);

        // 域名绑定
        ctx.db.execute(ctx.sql("spec-performance.domain.deleteByScenario"), Arrays.asList(scenarioId));
        int domainIndex = 0;
        for (Map<String, Object> row : PerfSupport.rows(body.get("domains"))) {
            String domain = PerfSupport.text(row.get("domain"), null);
            if (domain == null) {
                continue;
            }
            ctx.db.insert(ctx.sql("spec-performance.domain.insert"),
                    Arrays.asList(scenarioId, domain, PerfSupport.text(row.get("ip"), ""),
                            PerfSupport.truthy(row.get("enabled"), true) ? 1 : 0, domainIndex++));
        }

        // CSVDataSet：只接受本场景的参数化文件
        ctx.db.execute(ctx.sql("spec-performance.csvDataset.deleteByScenario"), Arrays.asList(scenarioId));
        int csvIndex = 0;
        for (Map<String, Object> row : PerfSupport.rows(body.get("csvDataSets"))) {
            Long fileId = PerfSupport.asLong(row.get("fileId"));
            if (fileId == null || ctx.db.one(ctx.sql("spec-performance.scenarioFile.idInScenarioData"),
                    Arrays.asList(fileId, scenarioId)) == null) {
                continue;
            }
            ctx.db.insert(ctx.sql("spec-performance.csvDataset.insert"),
                    Arrays.asList(scenarioId, fileId,
                            PerfSupport.truthy(row.get("split"), false) ? 1 : 0,
                            PerfSupport.truthy(row.get("includeHeader"), false) ? 1 : 0, csvIndex++));
        }

        // 变量：三类（自定义变量 / JMeter Properties / System Properties）
        ctx.db.execute(ctx.sql("spec-performance.variable.deleteByScenario"), Arrays.asList(scenarioId));
        Map<String, Object> variables = mapOf(body.get("variables"));
        for (String kind : VARIABLE_KINDS) {
            int order = 0;
            for (Map<String, Object> row : PerfSupport.rows(variables.get(kind))) {
                String name = PerfSupport.text(row.get("name"), null);
                if (name == null) {
                    continue;
                }
                ctx.db.insert(ctx.sql("spec-performance.variable.insert"),
                        Arrays.asList(scenarioId, kind, name, PerfSupport.text(row.get("value"), null),
                                PerfSupport.truthy(row.get("enabled"), true) ? 1 : 0, order++));
            }
        }

        // 监控采集改为**多级拓扑**（S-198）：见 MonitorTopologyHandler（…/monitor-topology）；
        // 场景在场景头绑定拓扑节点（monitorNodeId），不在高级配置里

        // 结果输出（自定义 JMeter 后端监听器）：一个场景一行
        saveResultSink(ctx, scenarioId, body.get("resultSink"), now);

        // 执行引擎版本选择：一个场景一行
        Object engineResult = saveEngine(ctx, scenarioId, body.get("engine"), now);
        if (engineResult != null) {
            // 选了不存在的安装包 → 明确报错（不静默留空：留空会让场景「看起来配好了、
            // 实际用执行机默认」——比直接报错更难查）
            return engineResult;
        }

        return ctx.ok(Map.of("saved", true));
    }

    /**
     * **执行引擎版本选择**：JMeter / JDK 安装目录名（留空即回落执行机默认）。
     *
     * <p><b>S-222：支持「选已登记的安装包」</b>。此前只能手填目录名（自由文本）——
     * 与 {@code perf_engine_pack.version} **零关联**，填错了平台不报错，
     * 一路传到执行机才炸「版本目录不存在」。</p>
     *
     * <p><b>怎么落</b>：前端给 {@code jmeterPackId} / {@code jdkPackId}（选了哪个包）
     * → 服务端**从包回填** {@code jmeter_version} / {@code jdk_version}（版本目录名）。
     * <b>version 两列照旧存目录名</b>——{@code ExecutionClaim} 下发的 {@code {jmeter,jdk}}
     * 要的就是目录名，保留它 ⇒ <b>claim 与 agent 一行不改</b>。</p>
     *
     * <p><b>自由填仍允许</b>（不选包时直接给目录名）：场景要能指定「执行机上还没登记的
     * 版本目录」（比如手工装的环境）。但**选了包就必须对得上**——包 id 不存在 → 1001。</p>
     */
    private static Object saveEngine(ScriptContext ctx, long scenarioId, Object raw, String now) {
        Map<String, Object> engine = mapOf(raw);
        String jmeter = PerfSupport.text(engine.get("jmeter"), "");
        String jdk = PerfSupport.text(engine.get("jdk"), "");
        Long jmeterPack = packIdOf(engine.get("jmeterPackId"));
        Long jdkPack = packIdOf(engine.get("jdkPackId"));

        // 选了包 → **以包为准**回填目录名（前端给的目录名可能与包对不上，以包为真源）
        if (jmeterPack != null) {
            Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.engine.pack.get"),
                    Arrays.asList(jmeterPack));
            if (row == null) {
                return ctx.error(1004, "JMeter 安装包不存在（id=" + jmeterPack + "）");
            }
            jmeter = PerfSupport.text(row.get("version"), "");
            if (jmeter.isEmpty()) {
                return ctx.error(1007, "该 JMeter 安装包没有版本目录名，请重新上传");
            }
        }
        if (jdkPack != null) {
            Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.engine.pack.get"),
                    Arrays.asList(jdkPack));
            if (row == null) {
                return ctx.error(1004, "JDK 安装包不存在（id=" + jdkPack + "）");
            }
            jdk = PerfSupport.text(row.get("version"), "");
            if (jdk.isEmpty()) {
                return ctx.error(1007, "该 JDK 安装包没有版本目录名，请重新上传");
            }
        }

        int updated = ctx.db.execute(ctx.sql("spec-performance.engine.update"),
                Arrays.asList(jmeter, jdk, jmeterPack, jdkPack, now, scenarioId));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("spec-performance.engine.insert"),
                    Arrays.asList(scenarioId, jmeter, jdk, jmeterPack, jdkPack, now));
        }
        return null;
    }

    /** 取一个 id（给不了就 null）。 */
    private static Long packIdOf(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number n) {
            return n.longValue();
        }
        try {
            return Long.valueOf(String.valueOf(value).trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static final List<String> SINK_TYPES = List.of("MYSQL", "INFLUXDB", "KAFKA", "RABBITMQ", "MQ");

    /**
     * **结果输出**配置：有则更新、无则插入。数据源类型白名单外回落 `MYSQL`；
     * **口令脱敏回显**——前端原样回传掩码 `******` 时保留库里的原值（与通知渠道同一做法）。
     *
     * <p>**口令可外置（TD-4）**：前端给 `secretEnv`（环境变量名）时，库里**只存引用** `env:名字`，
     * **不落明文**；真正下发到执行机时由 {@code ExecutionClaim} 从进程环境解析（见 {@link SinkSecret}）。</p>
     */
    private static void saveResultSink(ScriptContext ctx, long scenarioId, Object raw, String now) {
        Map<String, Object> sink = mapOf(raw);
        String type = PerfSupport.text(sink.get("sinkType"), "MYSQL").toUpperCase();
        if (!SINK_TYPES.contains(type)) {
            type = "MYSQL";
        }
        String secret;
        String secretEnv = PerfSupport.text(sink.get("secretEnv"), "");
        if (!secretEnv.isEmpty()) {
            secret = SinkSecret.ref(secretEnv);       // 只存引用，不落明文
        } else {
            secret = PerfSupport.text(sink.get("secret"), "");
            if ("******".equals(secret)) {
                Map<String, Object> existing = ctx.db.one(
                        ctx.sql("spec-performance.resultSink.secret"),
                        Arrays.asList(scenarioId));
                secret = existing == null || existing.get("secret") == null
                        ? "" : String.valueOf(existing.get("secret"));
            }
        }
        Integer batch = PerfSupport.asInt(sink.get("batchSize"));
        List<Object> params = new ArrayList<>(Arrays.asList(
                PerfSupport.truthy(sink.get("enabled"), false) ? 1 : 0,
                type,
                PerfSupport.text(sink.get("endpoint"), null),
                PerfSupport.text(sink.get("target"), null),
                PerfSupport.text(sink.get("username"), null),
                secret,
                PerfSupport.text(sink.get("table"), "perf_sample"),
                PerfSupport.text(sink.get("columns"), AdvancedGet.DEFAULT_COLUMNS),
                batch == null ? 100 : batch,
                now));
        int updated = ctx.db.execute(ctx.sql("spec-performance.resultSink.update"), append(params, scenarioId));
        if (updated == 0) {
            List<Object> insertParams = new ArrayList<>();
            insertParams.add(scenarioId);
            insertParams.addAll(params);
            ctx.db.insert(ctx.sql("spec-performance.resultSink.insert"), insertParams);
        }
    }

    /**
     * 超时与响应码 + **本场景覆盖的能力集**：有则更新、无则插入。
     *
     * @param capOverridesValue 场景覆盖的引擎能力集（**空 = 继承引擎默认**）
     *        ——S-234 P4 / S-229 ②：此前高级配置块该显哪些**完全由引擎一刀切**。
     */
    private static void saveSettings(ScriptContext ctx, long scenarioId, Object settingsValue, String now) {
        Map<String, Object> settings = mapOf(settingsValue);
        List<Object> params = new ArrayList<>(Arrays.asList(
                PerfSupport.asInt(settings.get("connectTimeoutMs")),
                PerfSupport.asInt(settings.get("responseTimeoutMs")),
                PerfSupport.asInt(settings.get("aggregateSec")),
                PerfSupport.text(settings.get("responseCodes"), null),
                // **覆盖集**（S-234 P4 / S-229 ②）：存成逗号分隔的文本
                // （与 `perf_engine.capabilities` 同一形态）；**空 = 继承引擎默认**。
                String.join(",", PerfSupport.texts(settings.get("capOverrides"))),
                // S-108 余·通用块扩展列：非标准通用块字段整体 JSON 存取（空对象存 NULL）
                extraJson(settings),
                now));
        int updated = ctx.db.execute(ctx.sql("spec-performance.advanced.update"),
                append(params, scenarioId));
        if (updated == 0) {
            List<Object> insertParams = new ArrayList<>();
            insertParams.add(scenarioId);
            insertParams.addAll(params);
            ctx.db.insert(ctx.sql("spec-performance.advanced.insert"),
                    insertParams);
        }
    }

    /** S-108 余：把非标准通用块字段序列化成 advanced_extra JSON；三字段全空返回 null。 */
    private static String extraJson(Map<String, Object> settings) {
        Map<String, Object> extra = new java.util.LinkedHashMap<>();
        for (String key : new String[]{"commandLine", "configFileIds", "portMappings"}) {
            Object value = settings.get(key);
            if (value != null) {
                extra.put(key, value);
            }
        }
        try {
            return extra.isEmpty() ? null : JSON.writeValueAsString(extra);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * **执行日志级别**：写进扩展表 `perf_scenario_log`（不动 advanced 主表）。
     * 白名单外的值回落**平台默认**（`perf.log.level`，缺省 ERROR）——前端下拉给的是白名单，这里兜住直接调接口的情况。
     */
    private static void saveLogLevel(ScriptContext ctx, long scenarioId, Object raw, String now) {
        String level = PerfSupport.logLevel(raw, PerfSupport.defaultLogLevel(ctx));
        int updated = ctx.db.execute(ctx.sql("spec-performance.log.update"),
                Arrays.asList(level, now, scenarioId));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("spec-performance.log.insert"),
                    Arrays.asList(scenarioId, level, now));
        }
    }

    private static List<Object> append(List<Object> params, Object value) {
        List<Object> result = new ArrayList<>(params);
        result.add(value);
        return result;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOf(Object value) {
        return value instanceof Map ? (Map<String, Object>) value : Map.of();
    }
}
