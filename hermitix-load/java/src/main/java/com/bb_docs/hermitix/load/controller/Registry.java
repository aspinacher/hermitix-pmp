package com.bb_docs.hermitix.load.controller;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Controller 的代理注册表：注册/心跳保活/掉线剔除的**状态**部分。
 *
 * <p>协议与 Go 版 {@code internal/protocol} 逐字一致（JSON 字段名）——
 * Rust 代理（agent-rs）不需要区分 Controller 是谁写的。
 *
 * <p><b>掉线剔除不在请求路径上做</b>（Go 的同一条决策）：正常请求会
 * 偶发变慢，而剔除本身秒级精度就够——由调用方起一个后台线程周期清。
 */
public final class Registry {

    /** 一台注册的代理。 */
    public static final class Agent {
        public final String id;
        /** 负载权重：CPU 核数（分片按它比例切）。 */
        public final int cpus;
        public final int maxVusers;
        volatile long lastSeenMs;
        /** 当前在跑的用户数（心跳自报）。 */
        volatile int inFlight;

        Agent(String id, int cpus, int maxVusers) {
            this.id = id;
            this.cpus = cpus;
            this.maxVusers = maxVusers;
            this.lastSeenMs = System.currentTimeMillis();
        }

        /** 是否掉线（超过 3 个心跳周期没消息）。 */
        boolean isDead(long nowMs) {
            return nowMs - lastSeenMs > 3 * 15_000L;
        }
    }

    private final Map<String, Agent> agents = new ConcurrentHashMap<>();

    /**
     * 注册。重名且活跃的代理拒绝（防误配置的双代理互相顶号）；
     * 重名但已掉线的视为重启再上线，接受。
     */
    public record RegisterResult(String agentId, boolean accepted, String message) {
    }

    public RegisterResult register(String id, int cpus, int maxVusers) {
        if (id == null || id.isBlank()) {
            return new RegisterResult("", false, "agentId 不能为空");
        }
        Agent existing = agents.get(id);
        long now = System.currentTimeMillis();
        if (existing != null && !existing.isDead(now)) {
            return new RegisterResult(id, false,
                    "代理 " + id + " 已注册且活跃（拒绝重名）");
        }
        agents.put(id, new Agent(id, cpus, maxVusers));
        return new RegisterResult(id, true, "");
    }

    /** 心跳：刷新存活时刻与在途数。未注册的代理心跳被拒（防串号）。 */
    public boolean heartbeat(String id, int inFlight) {
        Agent a = agents.get(id);
        if (a == null) {
            return false;
        }
        a.lastSeenMs = System.currentTimeMillis();
        a.inFlight = inFlight;
        return true;
    }

    /**
     * 清掉代理的任务份额(inFlight 归零)。
     *
     * <p>任务收尾时必须调:<b>不清的话代理会一直显示"在跑"</b>,
     * 管控台上看到的是一堆幽灵负载——机器其实早空了(Go 的
     * handleEvents 对 task_finished/task_failed 做同一件事)。
     */
    public void clearTask(String id) {
        Agent a = agents.get(id);
        if (a != null) {
            a.inFlight = 0;
        }
    }

    /** 活跃代理（按 CPU 算力降序——分片用它）。 */
    public List<Agent> live() {
        long now = System.currentTimeMillis();
        return agents.values().stream()
                .filter(a -> !a.isDead(now))
                .sorted((x, y) -> Integer.compare(y.cpus, x.cpus))
                .toList();
    }

    /** 剔除掉线代理。返回被剔的 id（日志用）。 */
    public List<String> reap() {
        long now = System.currentTimeMillis();
        List<String> reaped = new java.util.ArrayList<>();
        for (var e : agents.entrySet()) {
            if (e.getValue().isDead(now)) {
                reaped.add(e.getKey());
            }
        }
        for (String id : reaped) {
            agents.remove(id);
        }
        return reaped;
    }

    public int size() {
        return agents.size();
    }

    /** 诊断视图。 */
    public List<Map<String, Object>> view() {
        return agents.values().stream()
                .map(a -> Map.<String, Object>of(
                        "id", a.id,
                        "cpus", a.cpus,
                        "inFlight", a.inFlight,
                        "lastSeenMs", a.lastSeenMs))
                .toList();
    }
}