package com.bb_docs.hermitix.mock.server.kafka;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;

/**
 * Kafka Server 启动器（M03a + M03c）：**双端口**——协议端口（默认 19092）+
 * HTTP 查询端口（默认 19093，`hermitix.kafkaServer.queryPort`）。
 *
 * <p>两个端口共享同一份 store/offsets/groups（查询端点才有意义）；均为协议层挡板
 * （无 Groovy 引擎）。M03c 查询端点补上「脚本读 API 不可用」的缺口（无引擎）——
 * 联调/运维可 GET /__kafka/* 验证挡板到底收到了什么。
 *
 * <p>**每端口一线程**：基类 {@code AbstractNettyServerBootstrap.start()} 结尾是
 * `closeFuture().sync()`（阻塞到服务器关闭）——顺序调两个 start() 会让第二个永远
 * 起不来（实测：查询端口 30s 不 ready）。故 query 与协议端口各起一条守护线程，
 * 共享同一份 boss/worker 组与 store/offsets/groups（数据共享才使查询有意义）。
 */
public class KafkaServerStarter extends AbstractServerStarter {

    private AbstractNettyServerBootstrap<?> queryBootstrap;
    private final KafkaMessageStore store = new KafkaMessageStore();
    private final KafkaOffsetStore offsets = new KafkaOffsetStore();
    private final KafkaGroupStore groups = new KafkaGroupStore();

    public KafkaServerStarter() {
        int port = config.getInt("hermitix.kafkaServer.port", 19092);
        int queryPort = config.getInt("hermitix.kafkaServer.queryPort", port + 1);
        int bossThreads = config.getInt("hermitix.kafkaServer.bossThreads", 1);
        int workerThreads = config.getInt("hermitix.kafkaServer.workerThreads", 2);
        // M03c 收尾：可选文件持久化（persistDir 非空即开启——重启不丢已收消息）
        String persistDir = config.getString("hermitix.kafkaServer.persistDir", null);
        if (persistDir != null && !persistDir.isBlank()) {
            store.enablePersist(java.nio.file.Path.of(persistDir));
            log.info("Kafka 消息持久化已开启: {}", persistDir);
        }
        initNettyResources(bossThreads, workerThreads);
        this.bootstrap = new KafkaServerBootstrap(port, store, offsets, groups,
            bossGroup, workerGroup);
        this.queryBootstrap = new KafkaQueryBootstrap(queryPort, store, offsets,
            bossGroup, workerGroup);
    }

    @Override
    protected Runnable createBootstrap() {
        return () -> {
            // 每端口一线程（start() 阻塞到 closeFuture，见类注释）
            startOnThread(bootstrap, serverName());
            startOnThread(queryBootstrap, serverName() + "-Query");
            // 本线程等任一端口存活——两线程都退出即服务结束
            while (bootstrap.isStarted() || queryBootstrap.isStarted()) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        };
    }

    private void startOnThread(AbstractNettyServerBootstrap<?> server, String name) {
        Thread t = new Thread(() -> {
            try {
                server.start();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.error("{} 启动失败", name, e);
            }
        }, name + "-main");
        t.setDaemon(false);
        t.start();
    }

    @Override
    protected void shutdown() {
        if (bootstrap != null) {
            bootstrap.shutdown();
        }
        if (queryBootstrap != null) {
            queryBootstrap.shutdown();
        }
    }

    @Override
    protected String profileKey() {
        return "kafkaServer";
    }

    @Override
    protected String serverName() {
        return "Kafka";
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        return null;   // 协议层挡板：无 Groovy 脚本
    }
}
