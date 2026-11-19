package com.bb_docs.hermitix.load.agent;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 实时报表（live 行）的引擎级测试。
 *
 * <p><b>为什么单为它写一个引擎级测试</b>：docs/05 §1.2 要求"压测进行中
 * 屏幕有实时输出"——没有它，跑 5 分钟的压测期间屏幕只有两行启动日志，
 * 而"要不要现在就停"这类判断正需要它。这个行为跨了 emitter 线程、
 * 累计快照与渲染三处，单测 sink 或单测 reporter 都覆盖不到。
 *
 * <p>目标故意指向一个<b>没有服务的端口</b>：每轮 action 失败也算迭代
 * （transport_error 照进桶），所以测试不依赖 mockserver 起着——
 * 依赖外部服务会让这条测试时好时坏。
 */
class LiveReportTest {

    @Test
    void liveLinesAppearWhileRunning(@TempDir Path dir) throws Exception {
        // 闭端口:连不上 → 每轮 transport_error,照跑照计数。
        Files.writeString(dir.resolve("baseurl.dat"), "http://127.0.0.1:9\n");
        Path scen = dir.resolve("scenario.yaml");
        Files.writeString(scen, String.join("\n",
                "name: live测试",
                "script: {type: go, path: %s, name: com.bb_docs.hermitix.load.example.DemoScript}".formatted(
                        dash(System.getProperty("user.dir")) + "/bin/demo.jar"),
                "pool: {users: 2, workers: {compose: 1, send: 1}}",
                "throttle: {mode: closed}",
                "rampup: {mode: all}",
                "run: {mode: duration, durationSec: 3}",
                "params: [{name: baseUrl, source: local, local: {file: baseurl.dat, strategy: sequential}}]",
                ""), StandardCharsets.UTF_8);

        PrintStream origOut = System.out;
        ByteArrayOutputStream capture = new ByteArrayOutputStream();
        try {
            System.setOut(new PrintStream(capture, true, StandardCharsets.UTF_8));
            Runner.run(scen);
        } finally {
            System.setOut(origOut);
        }
        String out = capture.toString(StandardCharsets.UTF_8);

        // live 行的形状(与 TerminalReport.renderLive 一致):含 TPS 与"实时"
        long liveLines = out.lines().filter(l -> l.contains("TPS")).count();
        assertTrue(liveLines >= 2,
                "3 秒压测至少该出 2 行实时报表(默认 1s 节拍),实得 " + liveLines
                        + " 行。输出:\n" + tail(out, 600));
        assertTrue(out.contains("[场景运行中]"),
                "live 行应带 [场景运行中] 标识(与 Go 逐字一致),实得:\n" + tail(out, 400));
    }

    private static String dash(String p) {
        return p.replace('\\', '/');
    }

    private static String tail(String s, int n) {
        return s.length() <= n ? s : s.substring(s.length() - n);
    }
}