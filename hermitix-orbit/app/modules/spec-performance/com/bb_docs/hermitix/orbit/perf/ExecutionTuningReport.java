package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **调优报告**（`GET` / `POST .../executions/{id}/tuning-report`，`view` / `manage`）。
 *
 * <p>`POST` 按该次执行的报告指标，**用规则**分析瓶颈并给出调优建议，生成 Markdown 覆盖存库
 * （`perf_tuning_report`，一次执行一份）；`GET` 读回。建议来源是**规则**（Q9 的一种：无需大模型、确定性、可测）——
 * 错误率 / 响应时间 / 长尾 / 吞吐 / 主要错误 各自成规则。</p>
 */
public class ExecutionTuningReport implements ApiHandler {

    /** 错误率高于它算「稳定性问题」（5%）。 */
    private static final double ERROR_RATE_HIGH = 0.05;
    /** 平均响应高于它算「响应慢」（毫秒）。 */
    private static final double AVG_RT_HIGH = 1000;
    /** P95 高于它算「响应慢」（毫秒）。 */
    private static final double P95_HIGH = 2000;
    /** P99 / P95 高于它算「长尾明显」。 */
    private static final double TAIL_RATIO = 3;

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long executionId = ctx.pathId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();

        Map<String, Object> execution = ctx.db.one(
                ctx.sql("spec-performance.execution.getRaw"),
                Arrays.asList(executionId, projectId, workType));
        if (execution == null) {
            return ctx.error(1004, "执行记录不存在");
        }

        if (!"POST".equals(method)) {
            Map<String, Object> row = ctx.db.one(
                    ctx.sql("spec-performance.tuningReport.get"),
                    Arrays.asList(executionId));
            if (row == null) {
                return ctx.ok(Map.of("exists", false));
            }
            Map<String, Object> result = new LinkedHashMap<>(row);
            result.put("exists", true);
            result.put("format", "MARKDOWN");
            return ctx.ok(result);
        }

        String content = build(ctx, execution, executionId);
        String now = ctx.now();
        int updated = ctx.db.execute(
                ctx.sql("spec-performance.tuningReport.update"),
                Arrays.asList(content, now, executionId));
        if (updated == 0) {
            ctx.db.insert(ctx.sql("spec-performance.tuningReport.insert"),
                    Arrays.asList(executionId, content, now, now));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("exists", true);
        result.put("format", "MARKDOWN");
        result.put("content", content);
        result.put("updateTime", now);
        return ctx.ok(result);
    }

    private static String build(ScriptContext ctx, Map<String, Object> execution, long executionId) {
        Long scenarioId = PerfSupport.asLong(execution.get("scenario_id"));
        String scenarioName = null;
        if (scenarioId != null) {
            Map<String, Object> scenario = ctx.db.one(
                    ctx.sql("spec-performance.scenario.name"), Arrays.asList(scenarioId));
            if (scenario != null && scenario.get("name") != null) {
                scenarioName = scenario.get("name").toString();
            }
        }
        Map<String, Object> report = ctx.db.one(
                ctx.sql("spec-performance.report.latestAll"), Arrays.asList(executionId));

        List<String> findings = new ArrayList<>();
        List<String> advice = new ArrayList<>();

        Double errorRate = report == null ? null : PerfSupport.asDouble(report.get("error_rate"));
        Double avgRt = report == null ? null : PerfSupport.asDouble(report.get("avg_rt"));
        Double p95 = report == null ? null : PerfSupport.asDouble(report.get("p95_rt"));
        Double p99 = report == null ? null : PerfSupport.asDouble(report.get("p99_rt"));
        Double avgTps = report == null ? null : PerfSupport.asDouble(report.get("avg_tps"));
        Double total = report == null ? null : PerfSupport.asDouble(report.get("total_samples"));
        Long users = PerfSupport.asLong(execution.get("users"));

        if (report == null || total == null || total == 0) {
            findings.add("尚无有效结果回传，无法分析瓶颈");
            advice.add("等执行机回传结果后再生成调优报告");
        } else {
            if (errorRate != null && errorRate > ERROR_RATE_HIGH) {
                findings.add(String.format(Locale.ROOT, "错误率偏高：%.2f%%（阈值 %.0f%%）", errorRate * 100, ERROR_RATE_HIGH * 100));
                advice.add("排查失败取样器的错误信息（见错误汇总）——常见为断言失败 / 超时 / 依赖服务不稳定");
            } else if (errorRate != null && errorRate > 0.01) {
                findings.add(String.format(Locale.ROOT, "错误率 %.2f%%，略高", errorRate * 100));
                advice.add("关注偶发失败，确认是否环境抖动或边界请求");
            }
            if (avgRt != null && avgRt > AVG_RT_HIGH) {
                findings.add(String.format(Locale.ROOT, "平均响应偏高：%.0fms", avgRt));
                advice.add("对慢事务下钻（逐取样器），排查 DB 慢查询 / 外部依赖 / GC 停顿");
            }
            if (p95 != null && p95 > P95_HIGH) {
                findings.add(String.format(Locale.ROOT, "P95 偏高：%.0fms", p95));
                advice.add("多数请求也偏慢——检查服务端线程池 / 连接池是否够用");
            }
            if (p95 != null && p95 > 0 && p99 != null && p99 / p95 > TAIL_RATIO) {
                findings.add(String.format(Locale.ROOT, "长尾明显：P99(%.0fms) 远高于 P95(%.0fms)", p99, p95));
                advice.add("存在偶发慢请求——查连接池耗尽 / 缓存击穿 / 定时任务干扰 / 冷启动");
            }
            if (avgTps != null && avgTps > 0 && users != null && users >= 50 && avgTps < users) {
                findings.add(String.format(Locale.ROOT, "吞吐偏低：平均 TPS %.1f 低于并发 %d", avgTps, users));
                advice.add("单并发吞吐不足——优化瓶颈点或加大并发；同时确认**施压机自身**未成瓶颈");
            }
            if (findings.isEmpty()) {
                findings.add("核心指标健康：错误率低、响应时间与吞吐正常");
            }
        }

        List<Map<String, Object>> errors = report == null ? List.of() : ctx.db.list(
                ctx.sql("spec-performance.reportError.topOne"),
                Arrays.asList(report.get("id")));
        if (!errors.isEmpty()) {
            Map<String, Object> top = errors.get(0);
            findings.add("主要错误来自「" + value(top.get("sampler")) + "」（" + value(top.get("errorType"))
                    + "，共 " + value(top.get("count")) + " 次）");
        }
        if (advice.isEmpty()) {
            advice.add("本次无需特别调优；建议加大压力复测，寻找性能拐点与容量上限");
        }

        StringBuilder md = new StringBuilder();
        md.append("# 调优报告：").append(scenarioName == null ? "场景 #" + scenarioId : scenarioName).append("\n\n");
        md.append("- 执行编号：#").append(executionId).append("\n");
        md.append("- 并发：").append(value(execution.get("users"))).append("\n");
        md.append("- 状态：").append(value(execution.get("status"))).append("\n\n");

        md.append("## 一、瓶颈分析\n\n");
        for (String finding : findings) {
            md.append("- ").append(finding).append("\n");
        }
        md.append("\n## 二、调优建议\n\n");
        for (String item : advice) {
            md.append("- ").append(item).append("\n");
        }

        md.append("\n## 三、关键指标\n\n| 指标 | 值 |\n| --- | --- |\n");
        row(md, "总样本", value(report == null ? null : report.get("total_samples")));
        row(md, "成功率", errorRate == null ? "—" : String.format(Locale.ROOT, "%.2f%%", (1 - errorRate) * 100));
        row(md, "平均 / P95 / P99 RT",
                ms(avgRt) + " / " + ms(p95) + " / " + ms(p99));
        row(md, "平均 / 峰值 TPS",
                tps(avgTps) + " / " + tps(report == null ? null : report.get("max_tps")));
        md.append("\n---\n\n> 本报告由平台按执行指标**规则生成**（Markdown）；建议仅供参考，请结合链路 / 日志进一步定位。\n");
        return md.toString();
    }

    private static void row(StringBuilder md, String key, String value) {
        md.append("| ").append(key).append(" | ").append(value).append(" |\n");
    }

    private static String value(Object raw) {
        return raw == null ? "—" : raw.toString();
    }

    private static String ms(Double value) {
        return value == null ? "—" : String.format(Locale.ROOT, "%.0fms", value);
    }

    private static String tps(Object raw) {
        Double value = PerfSupport.asDouble(raw);
        return value == null ? "—" : String.format(Locale.ROOT, "%.2f", value);
    }
}
