package com.bb_docs.hermitix.orbit.agent;

import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 执行机主程序：注册 → 心跳/领取轮询循环。
 *
 * <p>主循环**只有一班轮询**（默认 5s）：空闲期它就是心跳（证明活着 + 刷指标）；claim 的响应
 * 平台侧会顺带刷心跳时间戳——所以不需要「心跳 + 领取」两条定时器。这是刻意的简化：
 * 平台侧 SQLite 单写者，执行机侧少一条循环就少一分无谓写放大。</p>
 *
 * <p>错误策略：任何一次轮询失败（平台重启、网络抖动、令牌换代）**只记日志继续转**，
 * 执行机是无人值守进程，退出没有意义。注册失败（节点没预建/维护中）也如此——管理员
 * 建好节点后的下一班轮询自动恢复。</p>
 */
public final class AgentMain {

    private static final System.Logger LOG = System.getLogger(AgentMain.class.getName());

    public static void main(String[] args) {
        AgentConfig config = new AgentConfig();
        if (config.password.isBlank()) {
            LOG.log(System.Logger.Level.ERROR, "缺少 AGENT_PASSWORD（服务账号口令）；执行机启动中止");
            System.exit(1);
            return;
        }
        LOG.log(System.Logger.Level.INFO, "执行机启动：{0}", config.describe());
        PlatformClient platform = new PlatformClient(config);
        ExecutionFlow flow = new ExecutionFlow(platform, config);

        AtomicLong nodeId = new AtomicLong();
        AtomicBoolean running = new AtomicBoolean(false);
        /** 运维任务（部署 / 停启 / 命令）是否在跑——与压测任务共用「单并发」：一次只跑一件事 */
        AtomicBoolean opsRunning = new AtomicBoolean(false);
        AgentLoop loop = new AgentLoop(config, platform, nodeId, running, opsRunning, flow, new OpsRunner());
        loop.runForever();
    }

    /** 轮询体（独立出来便于引擎接入与将来单测） */
    static final class AgentLoop {
        private final AgentConfig config;
        private final PlatformClient platform;
        private final AtomicLong nodeId;
        private final AtomicBoolean running;
        private final AtomicBoolean opsRunning;
        private final ExecutionFlow flow;
        private final OpsRunner opsRunner;

        AgentLoop(AgentConfig config, PlatformClient platform, AtomicLong nodeId, AtomicBoolean running,
                  AtomicBoolean opsRunning, ExecutionFlow flow, OpsRunner opsRunner) {
            this.config = config;
            this.platform = platform;
            this.nodeId = nodeId;
            this.running = running;
            this.opsRunning = opsRunning;
            this.flow = flow;
            this.opsRunner = opsRunner;
        }

        void runForever() {
            boolean firstFailure = true;
            while (true) {
                try {
                    tick();
                } catch (Exception failure) {
                    if (firstFailure) {
                        // 第一次失败打出完整堆栈（排障用）；后续只打摘要，避免刷屏
                        LOG.log(System.Logger.Level.WARNING, "一轮轮询失败（将继续）：{0}", failure.toString());
                        failure.printStackTrace();
                        firstFailure = false;
                    } else {
                        LOG.log(System.Logger.Level.WARNING, "一轮轮询失败（将继续）：{0}", failure.getMessage());
                    }
                }
                sleepQuietly();
            }
        }

        /** 一班轮询：未注册先注册；跑着任务（压测或运维）时只发心跳；空闲则先领压测、没有再看运维 */
        void tick() {
            if (nodeId.get() == 0) {
                register();
                return;
            }
            if (running.get() || opsRunning.get()) {
                heartbeat();
                return;
            }
            JsonNode claim = tryClaim();
            if (claim != null) {
                // 置位并发位，起工作线程跑完整流程（跑完自动复位；V1 单并发，不排队）
                if (running.compareAndSet(false, true)) {
                    JsonNode task = claim;
                    Thread worker = new Thread(() -> {
                        try {
                            flow.run(task);
                        } finally {
                            running.set(false);
                        }
                    }, "exec-" + claim.path("executionId").asLong());
                    worker.setDaemon(true);
                    worker.start();
                }
                return;
            }
            claimOps();
        }

        /**
         * 领取一条**运维任务**（部署 / 停止 / 命令）并在工作线程里跑掉，跑完回传退出码与输出。
         *
         * <p>与压测任务共用「单并发」：领取时同样置位并发位（`runningTasks` 会报 1），
         * 所以平台侧的压测派活会等这条命令跑完。</p>
         */
        private void claimOps() {
            Map<String, Object> body = new LinkedHashMap<>();
            // nodeId 是**执行机注册**（executor_node）给的 id，与运维中心的 ops_node id **不同空间**；
            // 一并报上 nodeName，运维中心按名把身份对到同名 ops_node 上（见 OpsAgentHandler.resolveNodeId）。
            body.put("nodeId", nodeId.get());
            body.put("nodeName", config.nodeName);
            JsonNode data = platform.post("/api/v1/ops/agent/claim", body).path("data");
            if (!data.path("claimed").asBoolean(false)) {
                return;
            }
            if (!opsRunning.compareAndSet(false, true)) {
                return;
            }
            JsonNode task = data;
            // 回传契约（S-31）：平台端按 **runId + seq** 收敛步骤——claim 载荷里本就没有 taskId
            long runId = task.path("runId").asLong();
            int seq = task.path("seq").asInt(0);
            LOG.log(System.Logger.Level.INFO, "领取运维任务 run={0} seq={1}（{2}）：{3}",
                    runId, seq, task.path("kind").asString(""), task.path("command").asString(""));
            Thread worker = new Thread(() -> {
                try {
                    OpsRunner.Result result = opsRunner.run(task);
                    Map<String, Object> report = new LinkedHashMap<>();
                    report.put("runId", runId);
                    report.put("seq", seq);
                    report.put("exitCode", result.exitCode());
                    report.put("output", result.output());
                    // 回传走重试（V2-4）：平台重启窗口内瞬时故障自动退避重试，避免任务永远停在「执行中」
                    ReportRetry.post(platform, "/api/v1/ops/agent/result", report);
                    LOG.log(System.Logger.Level.INFO, "运维任务 run={0} seq={1} 完成：exitCode={2}",
                            runId, seq, result.exitCode());
                } catch (Exception failure) {
                    LOG.log(System.Logger.Level.WARNING, "运维任务 run={0} seq={1} 执行异常：{2}",
                            runId, seq, failure.toString());
                } finally {
                    opsRunning.set(false);
                }
            }, "ops-" + runId + "-" + seq);
            worker.setDaemon(true);
            worker.start();
        }

        /** 注册：按名认领平台预建的节点身份；成功即上线 */
        private void register() {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("name", config.nodeName);
            body.put("address", localAddress());
            body.put("concurrency", config.concurrency);
            JsonNode data = platform.post("/api/v1/nodes/register", body).path("data");
            nodeId.set(data.path("nodeId").asLong(0));
            LOG.log(System.Logger.Level.INFO, "已注册并上线：nodeId={0}（{1}）",
                    nodeId.get(), data.path("name").asString(""));
        }

        /** 心跳：跑着任务时发（进度由引擎线程另报）；响应带回持有任务的平台状态——
         *  发现 STOPPED 即向引擎句柄发停止（用户在页面上点「停止」走的就是这条通道） */
        private void heartbeat() {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("cpuUsage", SystemLoad.cpuUsage());       // 真实机器负载（0–1），V2-3
            body.put("memoryUsage", SystemLoad.memoryUsage()); // 真实物理内存使用率（0–1）
            body.put("runningTasks", running.get() || opsRunning.get() ? 1 : 0);
            JsonNode holdings = platform.post("/api/v1/nodes/" + nodeId.get() + "/heartbeat", body)
                    .path("data").path("holdings");
            if (holdings.isArray()) {
                for (JsonNode holding : holdings) {
                    if ("STOPPED".equals(holding.path("status").asString(""))) {
                        LOG.log(System.Logger.Level.INFO, "平台已停止执行 #{0}，正在停止本地引擎",
                                holding.path("executionId").asLong());
                        JMeterRunner.CURRENT.get().stop();
                    }
                }
            }
        }

        /** 尝试领取：没活/并发满/节点异常都返回 null（响应里 claimed=false 不是错误）。 */
        private JsonNode tryClaim() {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("nodeId", nodeId.get());
            JsonNode data = platform.post("/api/v1/executions/claim", body)
                    .path("data");
            if (!data.path("claimed").asBoolean(false)) {
                if (!"没有待执行的任务".equals(data.path("reason").asString(""))) {
                    LOG.log(System.Logger.Level.INFO, "未领到：{0}", data.path("reason").asString(""));
                }
                return null;
            }
            return data;
        }

        private String localAddress() {
            try {
                return java.net.InetAddress.getLocalHost().getHostAddress();
            } catch (Exception failure) {
                return "unknown";
            }
        }

        private void sleepQuietly() {
            try {
                Thread.sleep(config.pollSeconds * 1000L);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private AgentMain() {
    }
}
