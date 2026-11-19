package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;
import com.bb_docs.hermitix.load.metrics.LatencyStat;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * prometheus sink：把 1 秒聚合桶转成 Prometheus 文本格式，推到 Pushgateway。
 *
 * <p>选 Pushgateway 而非暴露 /metrics 端点：压测引擎是短生命周期进程
 * （跑 5 分钟就退出），Pull 模式抓不到几次；Push 模式由引擎主动推，
 * 与压测的节拍天然一致。
 *
 * <p><b>尽力级</b>：Pushgateway 挂了不该让压测停摆——装配时用
 * {@link Buffered.Level#BEST_EFFORT}。
 *
 * <p>文本格式与 Go 版 {@code internal/sink.PrometheusSink.render} 逐字
 * 对应（{@code hermitix_<name>{labels} value ts_ms}），Grafana 面板
 * 与告警规则两版通用。
 */
public final class PrometheusSink implements Sink {

    private static final int TIMEOUT_MS = 5000;

    private final String baseUrl;
    private final String job;
    private final String agent;

    public PrometheusSink(String pushgatewayUrl, String job, String agent) {
        this.baseUrl = pushgatewayUrl == null || pushgatewayUrl.isEmpty()
                ? "http://127.0.0.1:9091" : stripSlash(pushgatewayUrl);
        this.job = job == null || job.isEmpty() ? "hermitix-load" : job;
        this.agent = agent == null ? "" : agent;
    }

    @Override
    public String name() {
        return "prometheus";
    }

    @Override
    public void write(Bucket b) {
        String body = render(b);
        // Pushgateway 的路径:/metrics/job/<job>[/agent/<agent>]。
        StringBuilder path = new StringBuilder(baseUrl)
                .append("/metrics/job/").append(pathEscape(job));
        if (!agent.isEmpty()) {
            // job 已是路径的一段,instance 改走 label 更稳(Pushgateway
            // 对 agent 路径段的转义规则与 job 不同),这里保持 Go 的行为:
            // 两版都推同一个 URL 形状,接收端配置一致。
            path.append("/agent/").append(pathEscape(agent));
        }
        try {
            HttpURLConnection conn = (HttpURLConnection)
                    new java.net.URL(path.toString()).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            conn.getInputStream().close();
            if (code / 100 != 2) {
                throw new RuntimeException("Pushgateway 返回 " + code);
            }
        } catch (Exception e) {
            throw new RuntimeException("prometheus 推送失败: " + e.getMessage(), e);
        }
    }

    @Override
    public void close() {
        // 无资源可释放(每个桶一次 HTTP,连接随响应关闭)。
    }

    /**
     * 把桶转成 Prometheus 文本格式。
     *
     * <p>事务名用 label 而非独立 metric 名：否则每出现一个新事务就要建一个
     * 新 metric，时序库基数膨胀，Grafana 查询也乱。
     */
    public String render(Bucket b) {
        StringBuilder out = new StringBuilder(512);
        long ts = b.ts * 1000; // Prometheus 时间戳是毫秒
        String base = baseLabels();

        write(out, "iterations", base, b.iterations.get(), ts);
        write(out, "vusers", base, b.vusers.get(), ts);
        write(out, "error_rate", base, b.errorRate(), ts);
        // 三段必须齐：缺哪一段，Grafana 上就看不出瓶颈在哪。
        write(out, "compose_ms", labels(base, "stage=\"compose\""), b.composeMs.avgMs(), ts);
        write(out, "net_ms", labels(base, "stage=\"net\""), b.netMs.avgMs(), ts);
        write(out, "process_ms", labels(base, "stage=\"process\""), b.processMs.avgMs(), ts);
        write(out, "conn_reuse_ratio", base, b.connReuse(), ts);
        write(out, "queue_req_len", base, b.queueReqLen.get(), ts);

        for (String kind : ErrKind.ALL) {
            int count = b.errors.getOrDefault(kind, ZERO).get();
            if (count > 0) {
                write(out, "errors", labels(base, "kind=\"" + kind + "\""), count, ts);
            }
        }

        for (var e : b.tx.entrySet()) {
            var t = e.getValue();
            String l = labels(base, "transaction=\"" + e.getKey() + "\"");
            write(out, "tx_count", l, t.latencyStat.count, ts);
            write(out, "tx_ms", labels(l, "stat=\"avg\""), t.latencyStat.avgMs(), ts);
            write(out, "tx_ms", labels(l, "stat=\"min\""), t.latencyStat.minMs, ts);
            write(out, "tx_ms", labels(l, "stat=\"max\""), t.latencyStat.maxMs, ts);
            write(out, "tx_ms", labels(l, "stat=\"p95\""),
                    LatencyStat.percentileOf(t.latencyStat.samples, 0.95), ts);
        }
        return out.toString();
    }

    private static void write(StringBuilder out, String name, String labels,
                              double value, long tsMs) {
        if (!labels.isEmpty()) {
            out.append("hermitix_").append(name).append('{').append(labels)
                    .append("} ").append(BucketJsonEscape.num(value))
                    .append(' ').append(tsMs).append('\n');
            return;
        }
        out.append("hermitix_").append(name).append(' ')
                .append(BucketJsonEscape.num(value)).append(' ').append(tsMs).append('\n');
    }

    /**
     * 在既有标签串后追加一个，正确地补逗号。
     *
     * <p>base 为空（单机部署，无 agent 标识）时不能加逗号——那会产出
     * {@code {,stage="net"}}，前导逗号在 Prometheus 文本格式里非法，
     * 有些解析器直接拒收整行，症状是"指标少了几个"而看不出原因。
     * 单机是默认形态，不是边缘情况。
     */
    private static String labels(String base, String add) {
        if (base.isEmpty()) {
            return add;
        }
        return base + "," + add;
    }

    private String baseLabels() {
        return agent.isEmpty() ? "" : "agent=\"" + agent + "\"";
    }

    private static String stripSlash(String s) {
        if (s.endsWith("/")) {
            return s.substring(0, s.length() - 1);
        }
        return s;
    }

    /** 路径段转义(job/agent 名常含中文或空格)。 */
    private static String pathEscape(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static final java.util.concurrent.atomic.AtomicInteger ZERO =
            new java.util.concurrent.atomic.AtomicInteger();
}