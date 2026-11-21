package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.nio.charset.StandardCharsets;

import tools.jackson.databind.ObjectMapper;

/** 性能插件的公共小工具：数字解析、请求体取值。 */
final class PerfSupport {

    /**
     * 压测执行**状态变化**时广播的事件名（`ctx.publish`）。
     *
     * <p>订阅方（各插件的事件处理器）用这个名字接；名字只是**插件之间的字符串约定**，内核不解释语义。
     * 载荷见各发布点：`executionId/scenarioId/scenarioName/projectId/workType/status/operator`
     * （`operator` 一律是**发起执行的人**的用户名；结果回传时另带
     * `errorRate/avgRt/avgTps/totalSamples/durationMs/reportId`）。</p>
     */
    static final String EVENT_EXECUTION_CHANGED = "perf.execution.changed";

    private PerfSupport() {
    }

    /** 组装事件载荷：成对传参，**空值直接跳过**（`Map.of` 不允许 null，这里顺手兜住）。 */
    /**
     * S-255：**未知载荷键显式拒绝**——写方拿到的成功必须是「存的=发的」（S-205 凭空成功同族；
     * e2e 误发的 groups/steps 被静默忽略才暴露）。发现未知键返回错误文案，全干净返回 null。
     */
    static String unknownKeyError(Map<String, Object> body, String... allowed) {
        for (String key : body.keySet()) {
            boolean known = false;
            for (String a : allowed) {
                if (a.equals(key)) {
                    known = true;
                    break;
                }
            }
            if (!known) {
                return "未知载荷键：" + key + "（允许：" + String.join(", ", allowed) + "）";
            }
        }
        return null;
    }

    static Map<String, Object> payload(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int index = 0; index + 1 < pairs.length; index += 2) {
            if (pairs[index + 1] != null) {
                map.put(String.valueOf(pairs[index]), pairs[index + 1]);
            }
        }
        return map;
    }

    /**
     * 存一版脚本（版本号自增、内容落文件存储），返回新版本号。
     *
     * <p>**脚本版本链是「当前脚本」的唯一事实来源**——上传、编辑保存、格式化、元件编辑都走这里，
     * 所以不会出现"改了但读到的还是旧脚本"。</p>
     */
    static int saveScriptVersion(ScriptContext ctx, long scenarioId, String filename, String content, String note) {
        long projectId = ctx.requireProjectId();
        Map<String, Object> maxRow = ctx.db.one(
                ctx.sql("spec-performance.scriptVersion.maxVersion"),
                java.util.Arrays.asList(scenarioId));
        int nextVersion = ((Number) maxRow.get("v")).intValue() + 1;
        String stored = ctx.files.save("perf/" + projectId + "/scenario-" + scenarioId + "/script",
                filename, content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        long versionId = ctx.db.insert(ctx.sql("spec-performance.scriptVersion.insert"),
                java.util.Arrays.asList(scenarioId, nextVersion, filename, stored, note,
                        ctx.user == null ? null : ctx.user.get("username"), ctx.now()));
        // S-18：新存一版即**生效版本**——把「生效指针」移到它（除「切版本」外，所有保存都走这里）。
        setActiveScript(ctx, scenarioId, versionId);
        // S-98b 遗留修复：JMX 文件行同步指到当前版本——文件行与版本链收敛，执行机任何取用通道
        // （claim 下发 / presign 直取 / 内容接口回落）都拿「生效版本」字节，而非上传时的旧字节。
        ctx.db.execute(ctx.sql("spec-performance.scenarioFile.updateScript"),
                java.util.Arrays.asList(stored, content.getBytes(java.nio.charset.StandardCharsets.UTF_8).length, scenarioId));
        return nextVersion;
    }

    /**
     * 把「**生效脚本版本**」指针移到 `versionId`（S-18，upsert）。
     *
     * <p>「切版本」＝**改这根指针**（{@link ScriptRestore}），**不落新版本**；存/改脚本＝追加一版后**把指针移过去**
     * （{@link #saveScriptVersion}）。缺指针时读侧回落「最新版本」——**老场景行为不变**。</p>
     */
    static void setActiveScript(ScriptContext ctx, long scenarioId, long versionId) {
        int updated = ctx.db.execute(ctx.sql("spec-performance.activeScript.set"),
                java.util.Arrays.asList(versionId, ctx.now(), scenarioId));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("spec-performance.activeScript.insert"),
                    java.util.Arrays.asList(scenarioId, versionId, ctx.now()));
        }
    }

    /** 数字或数字字符串转 Integer，其它返回 null。 */
    static Integer asInt(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.matches("-?\\d+") ? Integer.parseInt(text) : null;
    }

    /** 数字或数字字符串转 Long，其它返回 null。 */
    static Long asLong(Object value) {
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        if (value == null) {
            return null;
        }
        String text = value.toString();
        return text.matches("-?\\d+") ? Long.parseLong(text) : null;
    }

    /** 数字或数字字符串转 Double（响应时间/TPS 等指标带小数），其它返回 null。 */
    static Double asDouble(Object value) {
        if (value instanceof Number) {
            return ((Number) value).doubleValue();
        }
        if (value == null) {
            return null;
        }
        String text = value.toString();
        try {
            return Double.parseDouble(text);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** 请求体里的数组字段 → 对象列表（非数组 / 缺失即空）。 */
    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> rows(Object value) {
        if (!(value instanceof List)) {
            return List.of();
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object item : (List<Object>) value) {
            if (item instanceof Map) {
                result.add((Map<String, Object>) item);
            }
        }
        return result;
    }

    /**
     * **执行日志级别**（与 log4j2 / JMeter 的同一套词）：场景的「高级配置」里选，执行时下发给执行机，
     * 落到那台机器上 JMeter 的根 logger。
     */
    static final List<String> LOG_LEVELS =
            List.of("OFF", "FATAL", "ERROR", "WARN", "INFO", "DEBUG", "TRACE", "ALL");

    /** 默认日志级别：**ERROR**（JMeter 的默认——只记错误，跑起来不刷屏）。 */
    static final String DEFAULT_LOG_LEVEL = "ERROR";

    /**
     * **默认日志级别**的平台配置键（S-111）。缺省回落 {@link #DEFAULT_LOG_LEVEL}。
     *
     * <p>与 versions / strategies / engines / whitelist / max-error-rate 同一套外置机制：
     * 「`X_KEY`（`sys_config` 键）+ `DEFAULT_X`（Java 兜底）+ {@link #configText}（读）」——
     * 兜底值可被 `sys_config` 数据压制，运维在「基础配置」页即可改，无需重编译。</p>
     */
    static final String LOG_LEVEL_KEY = "perf.log.level";

    /**
     * 结果**聚合间隔**（秒）的平台默认键（S-111）。同一套外置机制；缺省回落 {@link #DEFAULT_AGGREGATE_SEC}。
     * 结果输出按它把采样聚合成时间序列；场景「高级配置」未单独设时用它。
     */
    static final String AGGREGATE_SEC_KEY = "perf.aggregate.sec";
    static final int DEFAULT_AGGREGATE_SEC = 300;

    /**
     * 「执行引擎」可选的 JMeter / JDK **安装目录名**清单（场景「高级配置 › 执行引擎」下拉的候选项）。
     *
     * <p>存在平台基础配置（`sys_config`）里，运维可在「基础配置」页维护；未设置时用内置默认。
     * 场景侧仍可自由填（下拉只是候选，不强制）——所以这是一份「已登记版本」的**建议清单**，不是白名单。</p>
     */
    static final String JMETER_VERSIONS_KEY = "perf.engine.jmeter.versions";
    static final String JDK_VERSIONS_KEY = "perf.engine.jdk.versions";
    static final String DEFAULT_JMETER_VERSIONS = "apache-jmeter-5.6.3,apache-jmeter-5.4.3";
    static final String DEFAULT_JDK_VERSIONS = "jdk8u492-b08,graalvm-17";

    /**
     * **监控拓扑层级标签**的建议清单（S-198）：监控配置页「层级」下拉的候选项。
     *
     * <p>与引擎/版本清单同一套外置机制（`sys_config` 键 + Java 兜底 + {@link #configText}）。
     * 层级是**自由文本**——本清单只是**建议**、不钉死层数，用户可任意填。</p>
     */
    static final String MONITOR_LEVELS_KEY = "perf.monitor.levels";
    static final String DEFAULT_MONITOR_LEVELS = "系统,模块,子模块,主机,中间件,数据库,缓存";

    /**
     * **测试目的**默认清单（S-100）：新建项目时若没有「测试方案」可依，就按这份**默认值**把项目字典种出来。
     * 存在平台基础配置（`sys_config` 的 `perf.strategy.defaults`）里、可改；改的是**新建项目**的种子，
     * 不改已建项目（已建项目的字典是它自己的数据）。
     *
     * <p>这维不叫「工作类型」——那是平台级概念（项目 × 类型的 8 类型维度）；场景里这一维叫**测试目的**。</p>
     */
    static final String STRATEGY_DEFAULTS_KEY = "perf.strategy.defaults";
    static final String DEFAULT_STRATEGIES = "基准测试,负载测试,容量测试,稳定性测试,浪涌测试,集合点测试";

    /**
     * 读一个 `sys_config` 文本（空 / 缺失回落 fallback）。
     *
     * <p><b>读不到表也回落</b>（S-234 P4）：{@code sys_config} 是**内核表**，正常情况下总在；
     * 但插件**独立部署**（插件包装到另一个库）或**单测的测试库**（只建插件自己的 schema）里
     * 它可能不存在 ⇒ 直接抛 {@code no such table: sys_config} 会把
     * 「读一个配置」变成「整个功能不可用」——**症状与原因隔着好几层**。
     * ⇒ 读不到就当「没配」，用 fallback。
     */
    static String configText(ScriptContext ctx, String key, String fallback) {
        Map<String, Object> row;
        try {
            row = ctx.db.one(ctx.sql("spec-performance.config.value"), java.util.Arrays.asList(key));
        } catch (RuntimeException ignored) {
            // 表不存在（独立部署 / 测试库）⇒ 当作「没配」
            return fallback;
        }
        String value = row == null || row.get("value") == null ? "" : row.get("value").toString().trim();
        return value.isEmpty() ? fallback : value;
    }

    /**
     * 把任意形状的取值转成**文本数组**（去空、去重、保序）。
     *
     * <p>用于「场景覆盖的能力集」这类**列表型配置**：前端可能给数组、
     * 也可能给逗号分隔的字符串 ⇒ 两种都收，落库存逗号分隔的文本
     * （与 {@code perf_engine.capabilities} 同一形态）。</p>
     *
     * @param raw 原始值（数组 / 逗号分隔串 / null）
     * @return 文本数组（**不抛**，形状不认识就回空表）
     */
    static List<String> texts(Object raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) {
            return out;
        }
        if (raw instanceof List<?> rows) {
            for (Object row : rows) {
                String text = text(row, null);
                if (text != null && !text.isBlank() && !out.contains(text)) {
                    out.add(text);
                }
            }
            return out;
        }
        String joined = text(raw, null);
        if (joined == null || joined.isBlank()) {
            return out;
        }
        for (String piece : joined.split(",")) {
            String text = piece.trim();
            if (!text.isEmpty() && !out.contains(text)) {
                out.add(text);
            }
        }
        return out;
    }

    /** 读一个 `sys_config` **整数**（空 / 缺失 / 非法一律回落 fallback——脏配置不带偏运行）。 */
    static int configInt(ScriptContext ctx, String key, int fallback) {
        String raw = configText(ctx, key, "");
        if (raw.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /**
     * **压测引擎清单**（S-64，**数据驱动**）：`id|名称|脚本格式|语言|扩展名`，多条以 `;` 分隔。
     *
     * <p>存在平台基础配置（`sys_config` 的 `perf.engines`）里——**可加自定义引擎**（改配置即生效，不重编译）；
     * 缺失 / 空回落内置默认（jmeter/k6/gatling/locust）。编辑器 / 高级配置 / 执行按它**声明的能力**分发。</p>
     */
    static final String ENGINES_KEY = "perf.engines";
    /**
     * 内置引擎清单。每行格式：`id|展示名|脚本格式|语言|扩展名|高级配置能力`。
     *
     * <p>**第 6 段（S-108）＝该引擎支持的「高级配置」块**（逗号分隔，见 {@link #ENGINE_CAPABILITIES}）——
     * 高级配置页据此**按能力显隐**，不再写死 `scriptFormat == jmx`。空＝只有**通用块**（超时/响应码、
     * 日志级别、参数化文件）。**只声明端到端真能生效的能力**：非 JMX 引擎的能力尚未落到执行机，
     * 故内置只给 jmeter 全套——「声明了却用不了」比「不显示」更坏。要开就改这行配置（不重编译）。</p>
     */
    static final String DEFAULT_ENGINES =
            "jmeter|JMeter|jmx|xml|jmx|listeners,engineVersion,sink,hosts,variables|线程组;"
            + "k6|k6|k6|javascript|js||executor;"
            + "gatling|Gatling|gatling|scala|scala||测试单元;"
            + "locust|Locust|locust|python|py||测试单元;";

    /**
     * 高级配置块的能力码（第 6 段取值）。改这里的**语义**要同步前端 {@code PerfScenarioEditor} 的显隐判断。
     * <ul>
     *   <li>{@code listeners} — 监听器白名单（JMeter 特有）</li>
     *   <li>{@code engineVersion} — 执行引擎版本（换 JMeter / JDK / 运行时安装）</li>
     *   <li>{@code sink} — 结果输出（后端监听器实时写库）</li>
     *   <li>{@code hosts} — 域名绑定（hosts 映射）</li>
     *   <li>{@code variables} — 变量（自定义 / Properties / System Properties）</li>
     * </ul>
     */
    static final List<String> ENGINE_CAPABILITIES =
            List.of("listeners", "engineVersion", "sink", "hosts", "variables");

    /**
     * **压测引擎清单**（S-64 数据驱动 · **S-222 真源改成表**）。
     *
     * <p><b>读取顺序</b>：① 表 {@code perf_engine}（真源，用户在页面上增删改的）；
     * ② 表为空 / 取不到 → {@code sys_config} 的 {@code perf.engines}（**降级为种子**，
     * 老配置不失效）；③ 都没有 → 内置默认。</p>
     *
     * <p><b>返回的形状不变</b>（{@code id} / {@code name} / {@code scriptFormat} /
     * {@code language} / {@code ext} / {@code advanced}）——前端与执行链不用改。</p>
     */
    static List<Map<String, Object>> engines(ScriptContext ctx) {
        List<Map<String, Object>> fromTable = enginesFromTable(ctx);
        if (!fromTable.isEmpty()) {
            return fromTable;
        }
        List<Map<String, Object>> list = parseEngines(configText(ctx, ENGINES_KEY, DEFAULT_ENGINES));
        return list.isEmpty() ? parseEngines(DEFAULT_ENGINES) : list;
    }

    /**
     * 从表 {@code engine_registry} 读清单（S-306 起真源；性能域读者固定 domain_code='PERF'）。
     *
     * <p><b>为什么要容错</b>：表是插件自己的，可它可能被重建过（重构期「库重建」口径），
     * 或测试库里根本没建。取不到就回落配置键，**不能整个功能挂掉**。</p>
     */
    private static List<Map<String, Object>> enginesFromTable(ScriptContext ctx) {
        List<Map<String, Object>> rows;
        try {
            rows = ctx.db.list(ctx.sql("spec-performance.engine.registry.list"),
                    java.util.Arrays.asList("PERF", "PERF"));
        } catch (RuntimeException ignored) {
            // 表不存在（老库 / 测试库）→ 用配置兜底
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", row.get("code"));
            item.put("name", row.get("name"));
            item.put("scriptFormat", row.get("scriptFormat"));
            item.put("language", row.get("language"));
            item.put("ext", row.get("extension"));
            // S-106：单元名随清单带出（表里空 = 不放键，前端回落通用「测试单元」）
            Object unitName = row.get("unitName");
            if (unitName != null && !String.valueOf(unitName).isBlank()) {
                item.put("unitName", unitName);
            }
            // 能力集：表里是逗号分隔串 → 转成列表（与配置解析出来的形状一致）
            // ⚠️ 列为 NULL 时 getOrDefault 命中的是「键存在值为 null」⇒ String.valueOf(null) = "null"
            // ⇒ 前端拿到 ['null'] 垃圾能力、能力块全隐藏（S-288 联调实测）——null 必须先归空串。
            Object capsRaw = row.get("capabilities");
            String capsText = capsRaw == null ? "" : String.valueOf(capsRaw);
            item.put("advanced", capabilities(capsText));
            list.add(item);
        }
        return list;
    }

    /** 解析引擎清单文本（包级可见：单测直接喂字符串，不必起库）。 */
    static List<Map<String, Object>> parseEngines(String raw) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (String row : raw.split(";")) {
            String[] parts = row.split("\\|", -1);
            if (parts.length < 1 || parts[0].trim().isEmpty()) {
                continue;
            }
            String id = parts[0].trim();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("name", part(parts, 1, id));
            item.put("scriptFormat", part(parts, 2, id));
            item.put("language", part(parts, 3, "plaintext"));
            item.put("ext", part(parts, 4, "txt"));
            // 第 6 段＝高级配置能力（S-108）；缺省＝空（只有通用块）——空是**诚实**的默认
            item.put("advanced", capabilities(parts.length > 5 ? parts[5] : ""));
            // 第 7 段（S-106）＝该引擎对「测试单元」的自称；缺省＝通用「测试单元」（前端回落同词）
            item.put("unitName", part(parts, 6, ""));
            list.add(item);
        }
        return list;
    }

    /** 逗号分隔的能力码 → 列表（去空、去重）。 */
    private static List<String> capabilities(String raw) {
        List<String> list = new ArrayList<>();
        for (String code : raw.split(",")) {
            String trimmed = code.trim();
            if (!trimmed.isEmpty() && !list.contains(trimmed)) {
                list.add(trimmed);
            }
        }
        return list;
    }

    private static String part(String[] parts, int index, String fallback) {
        return index < parts.length && !parts[index].trim().isEmpty() ? parts[index].trim() : fallback;
    }

    /**
     * **引擎 code 是否真实存在**（S-234 P4）。
     *
     * <p><b>为什么单独一个方法</b>：此前「引擎 ↔ 场景」这条引用**一半有校验、一半没有**
     * ——{@code PerfSceneHandler} 校验了，而 {@code ScenarioCreate} / {@code PerfSceneScripts}
     * 仍是自由文本（还写死 {@code "jmeter"} 兜底）⇒ 同一个字段**两套口径**，
     * 填错照样能存进去、照样带到执行机才炸。
     *
     * <p>判据＝<b>引擎清单里有没有这个 code</b>（表 {@code perf_engine}，取不到回落
     * {@code sys_config} 的 {@code perf.engines} 清单——与 {@link #engines} 同一口径）。
     *
     * @param ctx 当前请求上下文
     * @param engineCode 引擎 code
     * @return 存在则 true
     */
    static boolean engineExists(ScriptContext ctx, String engineCode) {
        if (engineCode == null || engineCode.isBlank()) {
            return false;
        }
        for (Map<String, Object> item : engines(ctx)) {
            if (engineCode.equals(item.get("id"))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 归一化一个引擎 code：**空 ⇒ null**（不写死某个引擎），
     * 非空但清单里没有 ⇒ **原样返回**（由调用方决定报不报）。
     *
     * <p><b>为什么不再兜底 {@code "jmeter"}</b>：写死兜底等于「填错也看不出」——
     * 用户没选引擎，库里却躺着一个 {@code jmeter}，执行时按 JMeter 跑。
     * 空就是空（**就近继承**是既有语义，见 {@code PerfPlanRun} 的 chain 解析）。</p>
     */
    static String normalizeEngine(Object raw) {
        String engine = text(raw, null);
        if (engine == null || engine.isBlank()) {
            return null;
        }
        return engine.trim();
    }

    /** 引擎 id → **脚本格式**（认不出按 `jmx`——JMeter 是首发、也是历史默认）。 */
    static String engineScriptFormat(ScriptContext ctx, String engineId) {
        for (Map<String, Object> item : engines(ctx)) {
            if (engineId != null && engineId.equals(item.get("id"))) {
                return String.valueOf(item.get("scriptFormat"));
            }
        }
        return "jmx";
    }

    /**
     * 结论**自动判定**的最大错误率：报告错误率 ≤ 它判 PASS，否则 FAIL（无报告 / 零样本判 PENDING）。
     * 基础配置（`sys_config`）可改；默认 1%。
     */
    static final String CONCLUSION_MAX_ERROR_RATE_KEY = "perf.conclusion.max-error-rate";
    static final double DEFAULT_MAX_ERROR_RATE = 0.01;

    /** 读一个 `sys_config` 数值（空 / 非数 / 缺失回落 fallback）。 */
    static double configDouble(ScriptContext ctx, String key, double fallback) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.config.value"),
                java.util.Arrays.asList(key));
        if (row != null && row.get("value") != null) {
            try {
                return Double.parseDouble(row.get("value").toString().trim());
            } catch (NumberFormatException ignored) {
                // 回落 fallback
            }
        }
        return fallback;
    }

    /**
     * 归一化日志级别：白名单外的（含空）一律回落 {@code fallback}。
     *
     * <p>给 `fallback` 是为了让**平台默认**（`perf.log.level`）也能当回落——见 {@link #defaultLogLevel}。</p>
     */
    static String logLevel(Object value, String fallback) {
        String level = value == null ? null : value.toString().trim().toUpperCase(java.util.Locale.ROOT);
        return level != null && LOG_LEVELS.contains(level) ? level : fallback;
    }

    /** 归一化日志级别，回落**内置**默认（{@link #DEFAULT_LOG_LEVEL}）。 */
    static String logLevel(Object value) {
        return logLevel(value, DEFAULT_LOG_LEVEL);
    }

    /** 生效的**默认**日志级别：读 `perf.log.level`（缺省 ERROR）；配了白名单外的值也回落 ERROR，不被脏配置带偏。 */
    static String defaultLogLevel(ScriptContext ctx) {
        return logLevel(configText(ctx, LOG_LEVEL_KEY, DEFAULT_LOG_LEVEL), DEFAULT_LOG_LEVEL);
    }

    /** 取字符串（空串按缺失处理，返回 fallback）。 */
    static String text(Object value, String fallback) {
        return value == null || value.toString().isEmpty() ? fallback : value.toString();
    }

    /** 取布尔（Boolean / 数字 / 字符串都认）；缺失或无法判读时返回 fallback。 */
    static boolean truthy(Object value, boolean fallback) {
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean) {
            return (Boolean) value;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0;
        }
        String text = value.toString();
        if ("true".equalsIgnoreCase(text) || "1".equals(text)) {
            return true;
        }
        if ("false".equalsIgnoreCase(text) || "0".equals(text)) {
            return false;
        }
        return fallback;
    }

    // ── Machine 资源（S-309 R2）：执行机 spec/status 的拆装与整列写回 ──

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** JSON 文本/二进制/Map → 可变 Map（H2 json 列读回 byte[]、MySQL 读回字符串，都认；损坏按空对象兜底）。 */
    @SuppressWarnings("unchecked")
    static Map<String, Object> parseJson(Object json) {
        if (json instanceof Map<?, ?> map) {
            return new LinkedHashMap<>((Map<String, Object>) map);
        }
        if (json instanceof byte[] bytes) {
            return parseJson(new String(bytes, StandardCharsets.UTF_8));
        }
        if (json == null) {
            return new LinkedHashMap<>();
        }
        try {
            return new LinkedHashMap<>(MAPPER.readValue(json.toString(), Map.class));
        } catch (Exception e) {
            return new LinkedHashMap<>();
        }
    }

    /** Map → JSON 文本（失败按空对象兜底）。 */
    static String writeJson(Map<String, Object> value) {
        try {
            return MAPPER.writeValueAsString(value == null ? Map.of() : value);
        } catch (Exception e) {
            return "{}";
        }
    }

    /**
     * 读一台执行机 Machine（含 spec/status 原文）；不存在返回 null。
     * S-309 R2：执行机=Machine 资源（ops_resource），id 即资源 id——NodeCreate/NodeRegister
     * 发放的就是它，agent 持有的 nodeId 与资源 id 同一空间。
     */
    static Map<String, Object> machine(ScriptContext ctx, long nodeId) {
        return ctx.db.one(ctx.sql("spec-performance.node.get"), List.of(nodeId));
    }

    /** 整列写回 Machine.status（handler 读改写后的落库出口；modify_time 一并刷新）。 */
    static void writeMachineStatus(ScriptContext ctx, long nodeId, Map<String, Object> status) {
        ctx.db.execute(ctx.sql("spec-performance.node.updateStatus"),
                List.of(writeJson(status), ctx.now(), nodeId));
    }

    /**
     * 占用位增减（claim +1 / report −1）：runningTasks 活在 status JSON 里，**读改写整列**是
     * 双方言唯一安全写法（H2 无 json_set）。夹到 0 以下按 0（幂等兜底）；Machine 不存在即跳过。
     */
    static void shiftMachineRunning(ScriptContext ctx, long nodeId, int delta) {
        Map<String, Object> machine = machine(ctx, nodeId);
        if (machine == null) {
            return;
        }
        Map<String, Object> status = parseJson(machine.get("statusJson"));
        int running = status.get("runningTasks") instanceof Number number ? number.intValue() : 0;
        status.put("runningTasks", Math.max(running + delta, 0));
        writeMachineStatus(ctx, nodeId, status);
    }

    /** 离线回收：占用位直接归零（S-305 语义在 Machine 侧的等价落法）。 */
    static void clearMachineRunning(ScriptContext ctx, long nodeId) {
        Map<String, Object> machine = machine(ctx, nodeId);
        if (machine == null) {
            return;
        }
        Map<String, Object> status = parseJson(machine.get("statusJson"));
        status.put("runningTasks", 0);
        writeMachineStatus(ctx, nodeId, status);
    }
}
