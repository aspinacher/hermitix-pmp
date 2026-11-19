package com.bb_docs.hermitix.load.api;

import java.time.Instant;

/**
 * 一段需要单独计时的业务过程，对应 LoadRunner 的 Transaction。
 *
 * <b>不可变</b>：Transaction 由 {@link Api#transaction} 创建、被
 * {@link Api#transactionEnd} 消费。做成不可变是为了让"提前结束 /
 * 结束后再结束"这类误用在编译期就被发现，而不是运行时得到一个
 * 莫名其妙的负耗时。
 */
public final class Transaction {

    /** 事务名。同名事务在报表里聚合成一行。 */
    public final String name;

    /** 计时开始时刻。 */
    public final Instant startedAt;

    public Transaction(String name, Instant startedAt) {
        this.name = name;
        this.startedAt = startedAt;
    }

    /** 是否已经开始计时。 */
    public boolean began() {
        return startedAt != null;
    }

    /**
     * 从事务开始至 end 的耗时。
     *
     * 传 null 表示"算到现在"（脚本中途看进度）；正常运行时应传
     * transactionEnd 里的结束时刻，保证与落指标的耗时一致。
     */
    public java.time.Duration elapsed(Instant end) {
        if (!began()) {
            return java.time.Duration.ZERO;
        }
        Instant e = (end == null) ? Instant.now() : end;
        java.time.Duration d = java.time.Duration.between(startedAt, e);
        // 时钟跳变（NTP 校正、虚拟机挂起恢复）会让 end 早于 start。
        // 返回负时长会让报表出现负的"平均耗时"——那比 0 更难解释。
        if (d.isNegative()) {
            return java.time.Duration.ZERO;
        }
        return d;
    }
}
