package com.bb_docs.hermitix.load.sink;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.bb_docs.hermitix.load.json.Json;
import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;
import com.bb_docs.hermitix.load.metrics.LatencyStat;

/**
 * Bucket 的 JSON 序列化。字段名与 Go 版 {@code internal/metrics.Bucket}
 * 的 json tag <b>逐字一致</b>——两版产出的 JSON 要能直接 diff
 * （阶段 3 的指标比对靠这个）。
 *
 * <p>P2 起组装统一走 {@link Json}（Jackson 3 内核，统一规范 §2）：
 * 数字格式（整数不带小数点）与转义口径由 Json 的 normalize 前置归一保证，
 * 与旧手写实现逐字节一致。BucketJsonEscape 仍被 sink 家族的
 * Prometheus/JarPlugin/Runner 等路径复用，不在本类职责内。
 */
public final class BucketJson {

    private BucketJson() {
    }

    public static String bucket(Bucket b) {
        return Json.write(toMap(b));
    }

    /**
     * Bucket → 有序 Map。字段顺序与旧手写实现（即 Go struct 定义）一致：
     * ts/iterations/vusers/composeMs/netMs/processMs/errors/
     * [errorsDetail]/tx/queueReqLen/queueResLen/connReuse。
     * JsonSink 终局汇总复用本方法，保证两处 total 形状单一来源。
     */
    public static Map<String, Object> toMap(Bucket b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ts", b.ts);
        m.put("iterations", b.iterations.get());
        m.put("vusers", b.vusers.get());
        m.put("composeMs", latency(b.composeMs));
        m.put("netMs", latency(b.netMs));
        m.put("processMs", latency(b.processMs));
        m.put("errors", errCounts(b));
        if (!b.errorsDetail.isEmpty()) {
            m.put("errorsDetail", intMap(b.errorsDetail));
        }
        m.put("tx", txMap(b));
        m.put("queueReqLen", b.queueReqLen.get());
        m.put("queueResLen", b.queueResLen.get());
        m.put("connReuse", b.connReuse());
        return m;
    }

    /** 三段耗时/事务延迟：{count,minMs,maxMs,sumMs,samples[]}。 */
    private static Map<String, Object> latency(LatencyStat s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("count", s.count);
        m.put("minMs", s.minMs);
        m.put("maxMs", s.maxMs);
        m.put("sumMs", s.sumMs);
        // 近似样本池(蓄水池,上限 50)也带上:分布式汇聚要它——
        // Controller 把各代理的池合并后再算分位数,分位数对
        // 各代理的 P95 求平均是错的(docs/05)。
        List<Object> samples = new ArrayList<>(s.samples.size());
        for (double v : s.samples) {
            samples.add(v);
        }
        m.put("samples", samples);
        return m;
    }

    /** 错误计数（按 ErrKind.ALL 固定顺序，零值也保留——与 Go 同形）。 */
    private static Map<String, Integer> errCounts(Bucket b) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (String k : ErrKind.ALL) {
            m.put(k, b.errors.getOrDefault(k, new java.util.concurrent.atomic.AtomicInteger()).get());
        }
        return m;
    }

    private static Map<String, Object> txMap(Bucket b) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (var e : b.tx.entrySet()) {
            var t = e.getValue();
            Map<String, Object> tx = new LinkedHashMap<>();
            tx.put("name", t.name);
            tx.put("latencyStat", latency(t.latencyStat));
            tx.put("errors", intMap(t.errors));
            out.put(e.getKey(), tx);
        }
        return out;
    }

    private static Map<String, Integer> intMap(Map<String, java.util.concurrent.atomic.AtomicInteger> m) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (var e : m.entrySet()) {
            out.put(e.getKey(), e.getValue().get());
        }
        return out;
    }
}
