package com.bb_docs.hermitix.load.serve;

import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 引擎服务模式入口：起 HTTP + 发现文件后常驻（桌面端的生命周期闭环
 * 由"桌面退出时调 stop 接口或直接杀进程"完成，与 Go 桌面的关窗即停同形）。
 *
 * <p>用法：{@code java com.bb_docs.hermitix.load.serve.Main [--port 0] [--dir 工作目录]}
 */
public final class Main {

    private static final Logger LOG = LoggerFactory.getLogger(Main.class);
    public static void main(String[] args) throws Exception {
        int port = 0;
        String token = "";
        Path dir = Path.of("").toAbsolutePath();
        Path discovery = dir.resolve("engine.json");
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port" -> port = Integer.parseInt(args[++i]);
                case "--token" -> token = args[++i];
                case "--dir" -> {
                    dir = Path.of(args[++i]).toAbsolutePath();
                    discovery = dir.resolve("engine.json");
                }
                default -> {
                    LOG.error("未知参数: {}", args[i]);
                    System.exit(2);
                }
            }
        }

        EngineApi api = new EngineApi(dir);
        EngineServer srv = EngineServer.start(port, discovery, api::dispatch, token);
        LOG.info("引擎服务已启动: HTTP http://127.0.0.1:{}  发现文件 {}", srv.port(), discovery);
        LOG.info("管道 {}（桌面本地通道，本期由 HTTP 兜底）", srv.pipeName());
        LOG.info("Ctrl+C 或关闭桌面端即停止。");
        if (!token.isEmpty()) {
            // token 走带外告知(不进发现文件——本机文件泄漏不等于远程凭证泄漏)
            LOG.info("远程连接: http://<本机IP>:{} + 令牌(带外分发)", srv.port());
        }

        // 常驻:线程都是守护的,main 线程 park 住直到收到停止信号。
        Thread.currentThread().join();
    }
}