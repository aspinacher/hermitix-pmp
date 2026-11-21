package com.bb_docs.hermitix.orbit.notification;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * S-88 P1 频控（22 册 §2.3）：同一作者**每分钟 ≤ 10 条**、`@全部` **每小时 ≤ 3 次**；超限拒绝并提示。
 *
 * <p>进程内滑动窗口计数——**防轰炸的硬闸门**（`@全部` 仅 MAINTAINER/管理员是另一道，见处理器）。
 * 重启清零可接受（防的是脚本式刷屏，不是审计需求）。P2 若要多实例一致再落表。</p>
 */
final class MsgRateLimit {

    private MsgRateLimit() {
    }

    private static final int SEND_LIMIT_PER_MINUTE = 10;
    private static final long MINUTE_MS = 60_000L;
    private static final int AT_ALL_LIMIT_PER_HOUR = 3;
    private static final long HOUR_MS = 3_600_000L;

    private static final Map<Long, Deque<Long>> SEND_TIMES = new ConcurrentHashMap<>();
    private static final Map<Long, Deque<Long>> AT_ALL_TIMES = new ConcurrentHashMap<>();

    record Result(boolean allowed, String reason) {
    }

    static Result checkSend(long authorId, long now) {
        Deque<Long> times = SEND_TIMES.computeIfAbsent(authorId, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= MINUTE_MS) {
                times.pollFirst();
            }
            if (times.size() >= SEND_LIMIT_PER_MINUTE) {
                return new Result(false, "发送过于频繁：每分钟最多 " + SEND_LIMIT_PER_MINUTE + " 条，请稍后再试");
            }
            times.addLast(now);
        }
        return new Result(true, null);
    }

    static Result checkAtAll(long authorId, long now) {
        Deque<Long> times = AT_ALL_TIMES.computeIfAbsent(authorId, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && now - times.peekFirst() >= HOUR_MS) {
                times.pollFirst();
            }
            if (times.size() >= AT_ALL_LIMIT_PER_HOUR) {
                return new Result(false, "@全部 发送过于频繁：每小时最多 " + AT_ALL_LIMIT_PER_HOUR + " 次");
            }
            times.addLast(now);
        }
        return new Result(true, null);
    }
}
