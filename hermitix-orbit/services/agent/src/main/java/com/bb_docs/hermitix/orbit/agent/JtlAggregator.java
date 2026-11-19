package com.bb_docs.hermitix.orbit.agent;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JTL 聚合器：跑完对 result.jtl（CSV）做一遍统计，产出平台 {@code ExecutionReportSave}
 * 需要的形状——概览指标（samples/错误率/RT 分位数/TPS）+ 逐取样器统计 + 错误记录。
 *
 * <p>不引 JMeter 的聚合器（它面向 GUI 报表）：这里只要一遍流式统计，自己写两百行以内、
 * 可单测、无 JMeter 依赖（CSV 列头自带名字，按列名取值，不依赖列序）。</p>
 *
 * <p>CSV 列（saveservice.properties 的默认输出）：timeStamp/elapsed/label/responseCode/
 * success/failureMessage/…——按**列名**解析，JMeter 版本变化不至于错位。</p>
 */
final class JtlAggregator {

    /** 单行统计：分位数所需的原始 RT 列表按 label 分组攒着，最后排序算分位 */
    private static final class LabelStats {
        long samples;
        long failures;
        long sumRt;
        long maxRt = Long.MIN_VALUE;
        long minRt = Long.MAX_VALUE;
        final List<Long> rtList = new ArrayList<>();
    }

    /** 聚合一个 CSV 格式的 jtl 文件；文件缺失或空时返回全零结果（不让回传失败） */
    static JMeterRunner.Result aggregate(Path jtl) throws Exception {
        JMeterRunner.Result result = new JMeterRunner.Result();
        Map<String, LabelStats> byLabel = new LinkedHashMap<>();
        Map<String, Long> errorCounts = new LinkedHashMap<>();
        // 报错日志（逐条失败样本；S-193）：封顶 1000 条，原始 ts，跑完再换成相对开始的偏移
        final int logCap = 1000;
        List<Map<String, Object>> failLines = new ArrayList<>();
        // 时间序列的**按秒**原始累计：秒 → [samples, sumRt, errors, maxThreads]（桶宽扫描结束后再定）
        Map<Long, long[]> perSec = new HashMap<>();
        long firstTs = Long.MAX_VALUE;
        long lastTs = Long.MIN_VALUE;

        if (Files.exists(jtl)) {
            try (BufferedReader reader = Files.newBufferedReader(jtl, StandardCharsets.UTF_8)) {
                String headerLine = reader.readLine();
                if (headerLine != null) {
                    String[] header = split(headerLine);
                    int tsIdx = index(header, "timeStamp");
                    int elapsedIdx = index(header, "elapsed");
                    int labelIdx = index(header, "label");
                    int codeIdx = index(header, "responseCode");
                    int okIdx = index(header, "success");
                    int msgIdx = index(header, "failureMessage");
                    int threadsIdx = index(header, "allThreads");

                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isBlank()) {
                            continue;
                        }
                        String[] fields = split(line);
                        if (fields.length <= okIdx) {
                            continue;
                        }
                        long ts = parse(fields, tsIdx);
                        long elapsed = parse(fields, elapsedIdx);
                        String label = labelIdx >= 0 ? fields[labelIdx] : "";
                        boolean ok = "true".equalsIgnoreCase(fields[Math.max(okIdx, 0)]);

                        LabelStats stats = byLabel.computeIfAbsent(label, key -> new LabelStats());
                        stats.samples++;
                        if (!ok) {
                            stats.failures++;
                            String code = codeIdx >= 0 ? fields[codeIdx] : "";
                            String message = msgIdx >= 0 ? fields[msgIdx] : "";
                            String errorKey = label + "|" + code + "|" + truncate(message, 120);
                            errorCounts.merge(errorKey, 1L, Long::sum);
                            if (failLines.size() < logCap) {
                                Map<String, Object> failLine = new LinkedHashMap<>();
                                failLine.put("ts", ts);
                                failLine.put("sampler", label);
                                failLine.put("code", code);
                                failLine.put("message", message);
                                failLines.add(failLine);
                            }
                        }
                        stats.sumRt += elapsed;
                        stats.maxRt = Math.max(stats.maxRt, elapsed);
                        stats.minRt = Math.min(stats.minRt, elapsed);
                        stats.rtList.add(elapsed);
                        long[] perSecond = perSec.computeIfAbsent(ts / 1000, key -> new long[4]);
                        perSecond[0]++;            // samples
                        perSecond[1] += elapsed;   // sumRt
                        if (!ok) {
                            perSecond[2]++;        // errors
                        }
                        if (threadsIdx >= 0) {
                            perSecond[3] = Math.max(perSecond[3], parse(fields, threadsIdx));   // 活跃线程数
                        }
                        firstTs = Math.min(firstTs, ts);
                        lastTs = Math.max(lastTs, ts + elapsed);
                    }
                }
            }
        }

        // 概览
        long total = 0;
        long fail = 0;
        List<Long> allRt = new ArrayList<>();
        long sumRt = 0;
        long minRt = Long.MAX_VALUE;
        long maxRt = Long.MIN_VALUE;
        for (LabelStats stats : byLabel.values()) {
            total += stats.samples;
            fail += stats.failures;
            allRt.addAll(stats.rtList);
            sumRt += stats.sumRt;
            minRt = Math.min(minRt, stats.minRt);
            maxRt = Math.max(maxRt, stats.maxRt);
        }
        Map<String, Object> metrics = result.metrics;
        metrics.put("totalSamples", total);
        metrics.put("successSamples", total - fail);
        metrics.put("failSamples", fail);
        metrics.put("errorRate", total > 0 ? (double) fail / total : 0.0);
        if (total > 0) {
            metrics.put("avgRt", round1((double) sumRt / total));
            metrics.put("minRt", minRt == Long.MAX_VALUE ? 0 : minRt);
            metrics.put("maxRt", maxRt == Long.MIN_VALUE ? 0 : maxRt);
            List<Long> sorted = new ArrayList<>(allRt);
            sorted.sort(Long::compareTo);
            metrics.put("medianRt", percentile(sorted, 0.50));
            metrics.put("p90Rt", percentile(sorted, 0.90));
            metrics.put("p95Rt", percentile(sorted, 0.95));
            metrics.put("p99Rt", percentile(sorted, 0.99));
            long windowMs = Math.max(1, lastTs - firstTs);
            double seconds = windowMs / 1000.0;
            metrics.put("avgTps", round1(total / seconds));
        }

        // 时间序列（趋势图用）：把按秒累计汇总成 ≤300 个桶——桶宽随总时长自适应
        if (total > 0 && lastTs >= firstTs) {
            long windowMs = Math.max(1, lastTs - firstTs);
            long bucketMs = Math.max(1000, (long) Math.ceil(windowMs / 300.0));
            result.bucketMs = bucketMs;
            int buckets = (int) (windowMs / bucketMs) + 1;
            long[] samples = new long[buckets];
            long[] bucketRt = new long[buckets];
            long[] errs = new long[buckets];
            long[] users = new long[buckets];
            for (Map.Entry<Long, long[]> entry : perSec.entrySet()) {
                long offset = Math.max(0, entry.getKey() * 1000 - firstTs);
                int bucket = (int) Math.min(buckets - 1, offset / bucketMs);
                samples[bucket] += entry.getValue()[0];
                bucketRt[bucket] += entry.getValue()[1];
                errs[bucket] += entry.getValue()[2];
                users[bucket] = Math.max(users[bucket], entry.getValue()[3]);
            }
            for (int bucket = 0; bucket < buckets; bucket++) {
                Map<String, Object> point = new LinkedHashMap<>();
                point.put("t", bucket * bucketMs);
                point.put("tps", round1(samples[bucket] * 1000.0 / bucketMs));
                point.put("rt", samples[bucket] > 0 ? round1((double) bucketRt[bucket] / samples[bucket]) : 0);
                point.put("users", users[bucket]);
                point.put("errors", errs[bucket]);
                result.series.add(point);
            }
        }

        // 逐取样器
        for (Map.Entry<String, LabelStats> entry : byLabel.entrySet()) {
            LabelStats stats = entry.getValue();
            List<Long> sorted = new ArrayList<>(stats.rtList);
            sorted.sort(Long::compareTo);
            Map<String, Object> sampler = new LinkedHashMap<>();
            sampler.put("label", entry.getKey());
            sampler.put("samples", stats.samples);
            sampler.put("failures", stats.failures);
            sampler.put("avgRt", stats.samples > 0 ? round1((double) stats.sumRt / stats.samples) : 0);
            sampler.put("p95Rt", sorted.isEmpty() ? 0 : percentile(sorted, 0.95));
            sampler.put("avgTps", stats.samples > 0 ? round1(stats.samples / Math.max(0.001,
                    result.durationMs / 1000.0)) : 0);
            result.samplers.add(sampler);
        }

        // 错误记录（按 label+code+message 合并计数）
        for (Map.Entry<String, Long> entry : errorCounts.entrySet()) {
            String[] parts = entry.getKey().split("\\|", 3);
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("sampler", parts.length > 0 ? parts[0] : "");
            error.put("errorType", parts.length > 1 ? parts[1] : "");
            error.put("message", parts.length > 2 ? parts[2] : "");
            error.put("count", entry.getValue());
            result.errors.add(error);
        }

        // 报错日志 → 相对开始（firstTs）的毫秒偏移；message = "响应码 说明"
        long origin = firstTs == Long.MAX_VALUE ? 0 : firstTs;
        for (Map<String, Object> line : failLines) {
            Map<String, Object> log = new LinkedHashMap<>();
            Object ts = line.get("ts");
            log.put("t", ts == null ? 0 : ((Number) ts).longValue() - origin);
            log.put("sampler", line.get("sampler"));
            log.put("level", "ERROR");
            String code = String.valueOf(line.get("code") == null ? "" : line.get("code"));
            String message = String.valueOf(line.get("message") == null ? "" : line.get("message"));
            String text = code.isEmpty() ? message : (message.isEmpty() ? code : code + " " + message);
            log.put("message", truncate(text, 2000));
            result.logs.add(log);
        }
        return result;
    }

    /** 尾部快照：样本总数、错误数、活跃线程（按 label 并发近似）、最近 10s 窗口 TPS */
    static final class Tail {
        long samples;
        long errors;
        long activeThreads;
        double recentTps;
    }

    /** 扫 JTL 尾部（执行期进度用，跑完前 jtl 一直在长）：与 {@link #aggregate} 同一套 CSV 解析 */
    static void tailStats(Path jtl, java.util.function.Consumer<Tail> consumer) throws Exception {
        if (!Files.exists(jtl)) {
            return;
        }
        Tail tail = new Tail();
        long windowStart = System.currentTimeMillis() - 10_000;
        try (BufferedReader reader = Files.newBufferedReader(jtl, StandardCharsets.UTF_8)) {
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return;
            }
            String[] header = split(headerLine);
            int tsIdx = index(header, "timeStamp");
            int elapsedIdx = index(header, "elapsed");
            int okIdx = index(header, "success");
            long activeWindow = System.currentTimeMillis() - 2_000;   // 活跃窗口：2s 内有完成的取样算活跃

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) {
                    continue;
                }
                String[] fields = split(line);
                if (fields.length <= Math.max(okIdx, 0)) {
                    continue;
                }
                tail.samples++;
                long ts = parse(fields, tsIdx);
                long elapsed = parse(fields, elapsedIdx);
                if (!"true".equalsIgnoreCase(fields[Math.max(okIdx, 0)])) {
                    tail.errors++;
                }
                if (ts >= activeWindow - elapsed) {
                    tail.activeThreads++;
                }
                if (ts >= windowStart) {
                    tail.recentTps += 1;
                }
            }
        }
        tail.recentTps = Math.round(tail.recentTps / 10.0 * 10.0) / 10.0;   // 10s 窗口 → 每秒
        consumer.accept(tail);
    }

    /** CSV 拆分：按引号规则处理（JMeter 的 CSV 转义：双引号包裹、内嵌双引号翻倍） */
    private static String[] split(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        fields.add(current.toString());
        return fields.toArray(new String[0]);
    }

    private static int index(String[] header, String name) {
        for (int i = 0; i < header.length; i++) {
            if (name.equals(header[i])) {
                return i;
            }
        }
        return -1;
    }

    private static long parse(String[] fields, int idx) {
        if (idx < 0 || idx >= fields.length) {
            return 0;
        }
        try {
            return Long.parseLong(fields[idx]);
        } catch (NumberFormatException failure) {
            return 0;
        }
    }

    /** 就近取位分位数（样本量小，不需要插值精度） */
    private static long percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty()) {
            return 0;
        }
        int idx = (int) Math.min(sorted.size() - 1, Math.round(p * (sorted.size() - 1)));
        return sorted.get(idx);
    }

    private static double round1(double value) {
        return Math.round(value * 10.0) / 10.0;
    }

    private static String truncate(String value, int limit) {
        return value.length() > limit ? value.substring(0, limit) : value;
    }

    private JtlAggregator() {
    }
}
