package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.StringJoiner;

/**
 * controller sink：把 1 秒聚合桶批量推给 Controller（distributed 模式）。
 *
 * <p>与 PrometheusSink 的关系：两者都是"实时回传"，差别只在接收方。
 * Prometheus 面向观测栈，Controller 面向 hermitix-load 自己的分布式汇聚
 * （分列报表、多 agent 分位数合并）。
 *
 * <p><b>尽力级</b>：Controller 挂了不该让压测停摆，丢最旧的桶并计数——
 * 丢弃量由 Controller 在报表里标注成数据缺口（docs/05：允许丢就
 * 必须让人知道）。
 *
 * <p>推送函数由装配层注入而不是 sink 自己去建 client：sink 的职责是
 * "攒批与序列化"，"怎么发"属于控制面客户端——两个职责混在一起，
 * 测试就得真起一个 Controller 才能验攒批逻辑。
 */
public final class ControllerSink implements Sink {

    /** 一批指标的 JSON 载荷。字段与 Go 侧 {@code protocol.MetricsBatch} 对应。 */
    public record Payload(String agentId, String bucketsJson, int count) {
    }

    /** 推送回调。由装配层注入（分布式模式下是 agentclient.Client）。 */
    public interface Push {
        void push(Payload batch);
    }

    private final Push push;
    private final String agentId;
    private final int maxBatch;

    /** 未攒满一批的桶（Java 侧 emitter 已按秒给增量桶，这里只攒批不合并）。 */
    private final Deque<Bucket> pending = new ArrayDeque<>();

    /** 因推送失败丢掉的桶数（随下一批上报，让缺口可见）。 */
    private int dropped;

    public ControllerSink(Push push, String agentId, int maxBatch) {
        this.push = push;
        this.agentId = agentId == null ? "" : agentId;
        this.maxBatch = maxBatch > 0 ? maxBatch : 32;
    }

    @Override
    public String name() {
        return "controller";
    }

    @Override
    public void write(Bucket b) {
        pending.addLast(b);
        if (pending.size() >= maxBatch) {
            flush();
        }
    }

    private void flush() {
        if (pending.isEmpty()) {
            return;
        }
        List<Bucket> batch = new ArrayList<>(pending.size());
        while (!pending.isEmpty()) {
            Bucket b = pending.pollFirst();
            batch.add(b);
            if (batch.size() >= maxBatch) {
                break;
            }
        }
        StringJoiner sj = new StringJoiner(",", "[", "]");
        for (Bucket b : batch) {
            sj.add(BucketJson.bucket(b));
        }
        try {
            push.push(new Payload(agentId, sj.toString(), batch.size()));
        } catch (RuntimeException e) {
            // 尽力级:推送失败丢这一批并计数,不让它停摆压测。
            dropped += batch.size();
        }
    }

    @Override
    public void close() {
        flush();
    }

    /** 因推送失败丢掉的桶数（终局报表"数据缺口"要它）。 */
    public int dropped() {
        return dropped;
    }
}