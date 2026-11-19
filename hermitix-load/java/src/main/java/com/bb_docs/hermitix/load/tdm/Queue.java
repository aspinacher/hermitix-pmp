package com.bb_docs.hermitix.load.tdm;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * 一个虚拟用户的 TDM 取数队列。与 Go 版 {@code pkg/tdm.Queue} 对应。
 *
 * <p>为什么每用户一个队列而不是共享：预取是按用户做的，共享队列会让
 * 一个用户把另一个用户的数据取走（"唯一账号"类压测直接失真）。
 *
 * <p>为什么需要 leaseId：预取的一批里通常用不完，剩余部分要归还给 TDM，
 * 否则数据被占满、其他测试取不到（Go 的 Release 注释）。
 */
public final class Queue {

    private final Deque<Client.Record> items = new ArrayDeque<>();
    private String leaseId = "";
    /** 数据池耗尽（TDM 侧没数据了）：与"暂时取不到"不同，值得报出来。 */
    private boolean exhausted;

    /** 填入一批数据（预取的结果）。 */
    public void fill(List<Client.Record> records, String leaseId) {
        if (records != null) {
            items.addAll(records);
        }
        if (leaseId != null && !leaseId.isEmpty()) {
            this.leaseId = leaseId;
        }
        if (records == null || records.isEmpty()) {
            exhausted = true;
        }
    }

    /** 取一条。空队列返回 null（调用方决定是同步取还是报错）。 */
    public Client.Record take() {
        return items.pollFirst();
    }

    /** 队列剩余条数（预取监控指标）。 */
    public int depth() {
        return items.size();
    }

    /** 当前租约标识（归还时用）。 */
    public String leaseId() {
        return leaseId;
    }

    /** 标记数据已耗尽。 */
    public void markExhausted() {
        exhausted = true;
    }

    public boolean exhausted() {
        return exhausted;
    }

    public boolean isEmpty() {
        return items.isEmpty();
    }
}
