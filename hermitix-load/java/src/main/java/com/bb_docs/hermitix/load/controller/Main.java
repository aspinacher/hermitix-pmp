package com.bb_docs.hermitix.load.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Controller 入口：起服务端后常驻。
 *
 * <p>用法：{@code java com.bb_docs.hermitix.load.controller.Main [--port 8080] [--token xxx]}
 *
 * <p>启动场景（分布式压测）：POST /api/controller/start
 * {@code {"scenario":"<yaml 原文>","users":400,"tps":0,"durationSec":0}}
 * ——Controller 按活跃代理的算力分片并下发。
 */
public final class Main {

    private static final Logger LOG = LoggerFactory.getLogger(Main.class);
    public static void main(String[] args) throws Exception {
        int port = 8080;
        String token = "";
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--token" -> token = args[++i];
                default -> {
                    LOG.error("未知参数: {}", args[i]);
                    System.exit(2);
                }
            }
        }

        ControllerServer srv = new ControllerServer(token);
        srv.start(port);

        // 启动场景的 HTTP 端点(单独 context,复用同一个 http server 的
        // 端口由 startScenario 的调用方决定——这里挂在 controller 的
        // 管理端口之外,避免与 agent 协议混淆)。
        LOG.info("分布式压测入口: POST /api/controller/start");
        LOG.info("  {\"scenario\":\"<yaml>\",\"users\":400,\"tps\":0,\"durationSec\":0}  Ctrl+C 停止。");

        Thread.currentThread().join();
    }
}