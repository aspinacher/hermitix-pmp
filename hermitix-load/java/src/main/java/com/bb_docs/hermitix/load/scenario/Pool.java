package com.bb_docs.hermitix.load.scenario;

/** 用户池——与 Go 版 {@code internal/scenario.Pool} 逐字段对应。 */
public final class Pool {

    public Worker workers = new Worker();
    /** 虚拟用户槽位数（closed 模式 = 逻辑并发）。 */
    public int users;
    public Queue queue = new Queue();

    public void applyDefaults(Pool d) {
        if (workers.compose <= 0) {
            workers.compose = d.workers.compose;
        }
        if (workers.send <= 0) {
            workers.send = d.workers.send;
        }
        if (users <= 0) {
            users = d.users;
        }
        if (queue.request <= 0) {
            queue.request = d.queue.request;
        }
        if (queue.response <= 0) {
            queue.response = d.queue.response;
        }
    }

    /** 三段流水线的线程池大小。 */
    public static final class Worker {
        /** 组装+处理段，CPU 密集。 */
        public int compose;
        /** 发送段，IO 密集。 */
        public int send;
    }

    /** 有界请求/响应队列容量。 */
    public static final class Queue {
        public int request;
        public int response;
    }
}
