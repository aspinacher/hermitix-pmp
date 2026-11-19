package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;

/**
 * 指标出口。与 Go 版 {@code internal/sink.Sink} 对应（刻意保持两方法：
 * 接入门槛低是"多数据源"能长出来的前提）。
 *
 * <p>写方是引擎的 runner 线程（多个虚拟用户并发 emit 同一个桶的副本），
 * 读方是 sink 自己的消费线程——所以实现必须自己保证线程安全。
 */
public interface Sink {

    /** sink 名称（term / json / html / jsonl / prometheus / controller / otlp）。 */
    String name();

    /** 写入一个 1 秒聚合桶（或任意副本）。 */
    void write(Bucket b);

    /** flush 并释放资源。 */
    void close();
}