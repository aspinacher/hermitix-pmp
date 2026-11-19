package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 给任意 Sink 包上有界队列与分级背压。与 Go 版 {@code internal/sink.Buffered}
 * 对应。
 *
 * <p><b>为什么需要它</b>：直接同步写入会让一个慢 sink（网络抖动）拖垮
 * 执行线程。分级的关键差异在队列满时：
 * <ul>
 *   <li><b>可靠级</b>：阻塞，等消费端腾出空位（本地文件是事后复盘的
 *       唯一凭据，丢一份就少一份）;</li>
 *   <li><b>尽力级</b>：丢最旧的桶，让新数据进来（远端不可达不该让压测
 *       停摆），丢弃量必须可见——否则没人知道数据有缺口。</li>
 * </ul>
 */
public final class Buffered implements Sink {

    /** 数据重要程度。 */
    public enum Level {
        RELIABLE, BEST_EFFORT
    }

    private final Sink inner;
    private final Level level;
    private final int capacity;

    private final ArrayDeque<Bucket> queue = new ArrayDeque<>();
    private final Object lock = new Object();
    private volatile boolean stopped;

    private final AtomicLong written = new AtomicLong();
    private final AtomicLong dropped = new AtomicLong();
    private final AtomicLong blocked = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    private final Thread consumer;

    public Buffered(Sink inner, Level level, int capacity) {
        this.inner = inner;
        this.level = level;
        this.capacity = capacity > 0 ? capacity : 64;
        this.consumer = new Thread(this::drain, "sink-" + inner.name());
        this.consumer.setDaemon(true);
        this.consumer.start();
    }

    @Override
    public String name() {
        return inner.name();
    }

    @Override
    public void write(Bucket b) {
        while (true) {
            synchronized (lock) {
                if (stopped) {
                    return; // 关后不再接受:静默丢好过抛错打断压测
                }
                if (queue.size() < capacity) {
                    queue.addLast(b);
                    lock.notifyAll();
                    return;
                }
                if (level == Level.BEST_EFFORT) {
                    queue.pollFirst(); // 丢最旧
                    dropped.incrementAndGet();
                    queue.addLast(b);
                    lock.notifyAll();
                    return;
                }
                // 可靠级:阻塞等空位
                blocked.incrementAndGet();
                try {
                    lock.wait();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
    }

    private void drain() {
        while (true) {
            Bucket b;
            synchronized (lock) {
                while (queue.isEmpty() && !stopped) {
                    try {
                        lock.wait();
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                if (queue.isEmpty()) {
                    return; // stopped 且队列空
                }
                b = queue.pollFirst();
                lock.notifyAll();
            }
            try {
                inner.write(b);
                written.incrementAndGet();
            } catch (RuntimeException e) {
                failed.incrementAndGet();
            }
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            stopped = true;
            lock.notifyAll();
        }
        try {
            consumer.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        inner.close();
    }

    /** 运行统计（终局报表"丢了多少"要它）。 */
    public long statWritten() {
        return written.get();
    }

    public long statDropped() {
        return dropped.get();
    }

    public long statBlocked() {
        return blocked.get();
    }

    public long statFailed() {
        return failed.get();
    }
}