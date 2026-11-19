package com.bb_docs.hermitix.orbit.agent;

import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一次执行的全流程：claim 的任务材料 → 下载文件 → JMeter 执行 → 聚合 → 回传平台。
 *
 * <p>把流程独立成类（而非全塞进 AgentLoop）：主循环只管「领取与调度」，这里只管「这一单怎么跑完」。
 * 任一步失败都**回传 FAILED 再退出**——执行记录不能死在执行机上：平台侧 PENDING/RUNNING
 * 永远等不到结果，人看到的就一直转圈。回传遇**瞬时故障**（平台重启窗口内连不上 / 5xx）会
 * **指数退避重试**（V2-4）；业务错误（平台已明确拒绝）不重试。</p>
 */
final class ExecutionFlow {

    private static final System.Logger LOG = System.getLogger(ExecutionFlow.class.getName());

    private final PlatformClient platform;
    private final AgentConfig config;
    /** 内嵌引擎（JMeter 在 agent JVM 内）与外部引擎（可换 JMeter / JDK 版本）——按配置与任务择一 */
    private final JMeterEngine embedded = new JMeterRunner();
    private final JMeterEngine external;

    ExecutionFlow(PlatformClient platform, AgentConfig config) {
        this.platform = platform;
        this.config = config;
        this.external = new ExternalJMeterRunner(config);
    }

    /**
     * 选引擎：执行机配了 `AGENT_JMETER_ENGINE=external`，或**本次任务指定了 JMeter / JDK 版本**
     * （版本只在外部引擎有意义）→ 外部；否则内嵌。
     */
    private JMeterEngine engineFor(JMeterRunner.Task task) {
        boolean wantsExternal = "external".equalsIgnoreCase(config.engine)
                || !task.jmeterVersion.isBlank() || !task.jdkVersion.isBlank();
        return wantsExternal ? external : embedded;
    }

    /** 跑一单：任何异常都吞掉并回传 FAILED，返回后主循环继续轮询下一班 */
    void run(JsonNode claim) {
        long executionId = claim.path("executionId").asLong();
        String slug = claim.path("projectSlug").asString("");
        String workType = claim.path("workType").asString("");
        String scenarioName = claim.path("scenarioName").asString("#" + executionId);
        LOG.log(System.Logger.Level.INFO, "开始执行 #{0}：{1}（{2}/{3}）",
                executionId, scenarioName, slug, workType);
        // S-64c：按**脚本格式**选引擎——目前只接了 JMX/JMeter；其余格式**快速失败**（别拿 JMeter 去跑 k6 脚本）
        String scriptFormat = claim.path("scriptFormat").asString("jmx");
        if (!"jmx".equalsIgnoreCase(scriptFormat)) {
            LOG.log(System.Logger.Level.WARNING, "执行 #{0}：脚本格式「{1}」的引擎适配器尚未接入，判失败",
                    executionId, scriptFormat);
            JMeterRunner.Result unsupported = new JMeterRunner.Result();
            unsupported.status = "FAILED";
            report(slug, workType, executionId, unsupported);
            return;
        }
        try {
            JMeterRunner.Task task = buildTask(claim, slug, workType);
            // 场景「高级配置」里的日志级别（默认 ERROR）：跑之前落到本机 JMeter 的根 logger
            task.logLevel = claim.path("logLevel").asString("ERROR");
            JMeterRunner.Result result = engineFor(task).run(task, progress ->
                    reportProgress(executionId, progress), PROGRESS_INTERVAL_MS);
            report(slug, workType, executionId, result);
            LOG.log(System.Logger.Level.INFO, "执行 #{0} 完成（{1}）：{2} 个样本、错误率 {3}%",
                    executionId, result.status, result.metrics.get("totalSamples"),
                    result.metrics.get("errorRate"));
        } catch (Exception failure) {
            LOG.log(System.Logger.Level.WARNING, "执行 #{0} 失败：{1}", executionId, failure.toString());
            JMeterRunner.Result failed = new JMeterRunner.Result();
            failed.status = "FAILED";
            report(slug, workType, executionId, failed);
        }
    }

    /** 进度间隔（毫秒）：10s 足够页面看着"活着"，又不至于给平台添高频写 */
    private static final long PROGRESS_INTERVAL_MS = 10_000;

    /** 上报进度（写平台 perf_execution_node；失败只记日志——进度丢了不影响执行与报告） */
    private void reportProgress(long executionId, JMeterRunner.Progress progress) {
        try {
            Map<String, Object> snapshot = new LinkedHashMap<>();
            snapshot.put("activeThreads", progress.activeThreads);
            snapshot.put("tps", progress.tps);
            snapshot.put("errorCount", progress.errorCount);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("pct", progress.pct);
            body.put("snapshot", snapshot);
            platform.post("/api/v1/executions/" + executionId + "/progress", body);
        } catch (Exception failure) {
            LOG.log(System.Logger.Level.WARNING, "进度上报 #{0} 失败（忽略）：{1}",
                    executionId, failure.getMessage());
        }
    }

    /**
     * 取一份文件字节（V2-2）：任务带了**预签名下载 URL** 就**直连对象存储**拉原始字节
     * （跳过 Base64 信封——大脚本 / 参数化文件省带宽、省平台内存）；没有 URL（本地存储）或直取失败
     * 就**回落**平台内容接口（Base64）。
     */
    private byte[] fetchFile(String slug, String workType, long fileId, String downloadUrl) {
        if (downloadUrl != null && !downloadUrl.isBlank()) {
            try {
                return platform.download(downloadUrl);
            } catch (RuntimeException failure) {
                LOG.log(System.Logger.Level.WARNING,
                        "直取文件 #{0} 失败，回落平台内容接口：{1}", fileId, failure.getMessage());
            }
        }
        String base = "/api/v1/projects/" + slug + "/" + workType;
        JsonNode content = platform.get(base + "/files/" + fileId + "/content").path("data");
        return Base64.getDecoder().decode(content.path("content").asString(""));
    }

    /** 组装任务材料：文件下载（JMX 全量读进内存；数据文件写工作目录在 runner 里做） */
    private JMeterRunner.Task buildTask(JsonNode claim, String slug, String workType) {
        JsonNode files = claim.path("files");
        byte[] jmx = null;
        Map<String, byte[]> dataFiles = new LinkedHashMap<>();
        for (JsonNode file : files) {
            long fileId = file.path("id").asLong();
            String kind = file.path("kind").asString("");
            String filename = file.path("filename").asString("file-" + fileId);
            byte[] bytes = fetchFile(slug, workType, fileId, file.path("downloadUrl").asString(""));
            if ("JMX".equals(kind)) {
                jmx = bytes;
            } else {
                dataFiles.put(filename, bytes);
            }
        }
        if (jmx == null) {
            throw new IllegalStateException("任务没有 JMX 脚本（启用文件里没有 kind=JMX）");
        }

        List<Map<String, Object>> groups = new ArrayList<>();
        for (JsonNode group : claim.path("groups")) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("groupName", group.path("groupName").asString(group.path("name").asString("")));
            row.put("users", group.path("users").asInt(1));
            row.put("rampUpSec", group.path("rampUpSec").asInt(1));
            row.put("durationSec", group.path("durationSec").asInt(0));
            row.put("loops", group.path("loops").asInt(1));
            row.put("mode", group.path("mode").asString("ITERATION"));
            row.put("onError", group.path("onError").asString("CONTINUE"));
            groups.add(row);
        }

        Map<String, String> env = new LinkedHashMap<>();
        for (JsonNode item : claim.path("env")) {
            env.put(item.path("envKey").asString(""), item.path("envValue").asString(""));
        }
        Map<String, String> dns = new LinkedHashMap<>();
        for (JsonNode item : claim.path("dns")) {
            dns.put(item.path("domain").asString(""), item.path("ip").asString(""));
        }
        JMeterRunner.Task task = new JMeterRunner.Task(claim.path("executionId").asLong(), jmx, groups, env, dns);
        // 结果输出（后端监听器）配置：随任务下发（平台侧来自场景「高级配置 › 结果输出」）。
        // 平台未启用时字段缺省，这里就是空 map——执行机据此决定挂不挂输出元件。
        JsonNode sink = claim.path("resultSink");
        if (sink.isObject()) {
            sink.properties().forEach(entry ->
                    task.resultSink.put(entry.getKey(), entry.getValue().asString("")));
        }
        // 执行引擎版本选择（场景「高级配置 › 执行引擎」）：指定了 JMeter / JDK **安装目录名**即走外部引擎
        JsonNode engine = claim.path("engine");
        if (engine.isObject()) {
            task.jmeterVersion = engine.path("jmeter").asString("");
            task.jdkVersion = engine.path("jdk").asString("");
        }
        return task;
    }

    /**
     * 回传结果（复用平台既有 ExecutionReportSave；failSamples 为 0 的失败也要回，让记录终结）。
     *
     * <p>投递走 {@link ReportRetry}——平台重启窗口内**瞬时故障自动指数退避重试**（V2-4），
     * 否则执行会永远停在 RUNNING。</p>
     */
    private void report(String slug, String workType, long executionId, JMeterRunner.Result result) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", result.status);
        body.put("durationMs", result.durationMs > 0 ? result.durationMs : 0);
        body.put("metrics", result.metrics);
        body.put("samplers", result.samplers);
        body.put("errors", result.errors);
        // 报错日志（逐条失败样本；S-193）——平台落 perf_report_log，记录页「报错日志」页签看
        body.put("logs", result.logs);
        body.put("bucketMs", result.bucketMs);
        body.put("series", result.series);
        ReportRetry.post(platform, "/api/v1/projects/" + slug + "/" + workType
                + "/executions/" + executionId + "/report", body);
    }
}
