package com.bb_docs.hermitix.load.agent;

import com.bb_docs.hermitix.load.metrics.Bucket;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 逐秒指标的**进程内分接头**（tap）：serve 的 SSE 客户端从这里拿实时数据。
 *
 * <p>为什么挂在 SinkHub 的每秒循环上：那一处已经有"该秒增量桶 + 累计快照"
 * 两个现成产物（sink 与 live 行都在消费它），SSE 只是第三个订阅者——
 * 再造一个轮询循环会让三处各自取快照，时刻不同步。
 *
 * <p>线程模型：SinkHub 的 emitter 线程是唯一生产者；SSE 客户端线程是
 * 消费者。CopyOnWriteArrayList 让"订阅/退订"与"逐秒广播"无锁交错
 * （订阅是低频操作，遍历是每秒一次的常态）。
 */
public final class MetricsTap {

    /** 一个实时订阅者。参数是该秒的增量桶与累计快照。 */
    public interface Listener {
        void onSecond(Bucket incremental, Bucket cumulative);
    }

    private static final MetricsTap INSTANCE = new MetricsTap();

    public static MetricsTap get() {
        return INSTANCE;
    }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    /**
     * 最近几秒的<b>增量桶</b>环(供代理拉走转发给 Controller)。
     *
     * <p>为什么存增量桶而不是累计快照:Controller 的 mergeFrom 是计数
     * 累加——代理转发累计值 N 次就重复计 N 倍;秒桶(差分)转发才对。
     * 环容量 10:代理 2 秒轮询一次,即使抖动几秒也不丢秒;
     * 丢了的秒靠 ts 对齐,不假装连续。
     */
    private final java.util.Deque<Sequenced> seconds = new java.util.concurrent.ConcurrentLinkedDeque<>();
    private static final int MAX_SECONDS = 10;

    /** 秒桶 + 单调序列号。水位用 seq 而不是 ts:收尾桶与常规桶可能
     * 同秒(ts 是秒粒度),"ts > since"会把收尾桶永久滤掉(分布式
     * 冒烟实测差值 259~301);seq 严格递增,一个都不会漏。 */
    public record Sequenced(long seq, Bucket bucket) {
    }

    private final java.util.concurrent.atomic.AtomicLong seqGen =
            new java.util.concurrent.atomic.AtomicLong();

    /** 订阅（SSE 连接建立时调用）。返回的 Runnable 用于退订。 */
    public Runnable subscribe(Listener l) {
        listeners.add(l);
        return () -> listeners.remove(l);
    }

    /** SinkHub 每秒调用一次（有数据才调，与 live 行同一判据）。 */
    void emit(Bucket incremental, Bucket cumulative) {
        // 秒桶入环(同一判据:有增量才有桶;seq 单调递增)
        seconds.addLast(new Sequenced(seqGen.incrementAndGet(), incremental));
        while (seconds.size() > MAX_SECONDS) {
            seconds.pollFirst();
        }
        for (Listener l : listeners) {
            try {
                l.onSecond(incremental, cumulative);
            } catch (RuntimeException e) {
                // 一个订阅者(断开的 SSE 连接)不能拖垮其它订阅者与引擎
            }
        }
    }

    /** 当前订阅数(诊断用)。 */
    public int subscriberCount() {
        return listeners.size();
    }

    /**
     * 取 seq &gt; since 的秒桶(代理按 seq 增量拉,转发给 Controller)。
     * 返回按序;同时给出最新 seq 作游标。
     */
    public record Drain(List<Bucket> buckets, long cursor) {
    }

    public Drain drainSince(long sinceSeq) {
        List<Bucket> out = new java.util.ArrayList<>();
        long cursor = sinceSeq;
        for (Sequenced s : seconds) {
            if (s.seq() > sinceSeq) {
                out.add(s.bucket());
                cursor = s.seq();
            }
        }
        return new Drain(out, cursor);
    }
}