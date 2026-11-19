package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.reporter.TerminalReport;

import java.time.Duration;

/**
 * term sink：每个增量桶打一行实时报表。与 Go 侧 term sink 对应
 * （reporter 的 live 行是同一个 Snapshot 口径）。
 *
 * <p>写方是 sink 的消费线程，println 由它独享——多个 sink 各自一行
 * 不会互相插字节（println 内部对行缓冲是原子追加的）。
 *
 * <p>本类与 SinkHub 的实时行、Runner 的终局/SLA 表都是<b>报表输出</b>
 * （stdout 数据通道），不改走 SLF4J——日志在 stderr、报表在 stdout，
 * CLI 管道互不污染（P2 日志统一决策，2026-11-18）。
 * 不会互相插字节（println 内部对行缓冲是原子追加的）。
 */
public final class TermSink implements Sink {

    @Override
    public String name() {
        return "term";
    }

    @Override
    public void write(Bucket b) {
        TerminalReport.Snapshot s = TerminalReport.snapshotOf(b,
                Duration.ofSeconds(1), 0, 0);
        System.out.println(TerminalReport.renderLive(s));
    }

    @Override
    public void close() {
    }
}