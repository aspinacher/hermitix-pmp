package com.bb_docs.hermitix.load.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SLA 未达成时的退出码：CI 靠它接住"这次压测不达标"。
 *
 * <p>依据 Go 侧 {@code cmdRun} 的注释："SLA 未达成要以非零退出结束：
 * 否则 CI 永远接不住。此前无论如何 return nil，SLA 的判定结果只打在
 * 终端里，没有任何程序能读到它——那等于 SLA 白做了。"
 *
 * <p>本测试用子进程而不是直接调 {@code Runner.run}：退出码只在进程
 * 出口处可见，进程内断言看不到它（直接调 run 拿到返回值也一样，
 * 但那样验证不到 main 的 System.exit 路径——而 CI 读的正是后者）。
 */
class SlaExitCodeTest {

    /**
     * SLA 达标 → 退出码 0。
     *
     * <p>目标故意指向<b>没有服务的端口</b>：每轮失败也算迭代
     * （transport_error 照进桶），所以不依赖 mockserver 起着；
     * 而"错误率 > 0"的场景配一条宽松 SLA 就能达标。
     */
    @Test
    void slaPassingExitsZero(@TempDir Path dir) throws Exception {
        // 闭端口:连不上 → 每轮 transport_error
        Files.writeString(dir.resolve("baseurl.dat"), "http://127.0.0.1:9\n");
        Path jar = Path.of("").toAbsolutePath().resolve("bin/demo.jar");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(jar),
                "bin/demo.jar 不存在（tools\\build\\java.cmd jar examples/java/demo）");

        Path scen = dir.resolve("pass.yaml");
        Files.writeString(scen, String.join("\n",
                "name: sla达标",
                "script: {type: go, path: %s, name: com.bb_docs.hermitix.load.example.DemoScript}".formatted(
                        jar.toString().replace('\\', '/')),
                "pool: {users: 1, workers: {compose: 1, send: 1}}",
                "throttle: {mode: closed}",
                "rampup: {mode: all}",
                "run: {mode: iterations, iterations: 10}",
                "params: [{name: baseUrl, source: local, local: {file: baseurl.dat, strategy: sequential}}]",
                "sla:",
                "  - {name: 宽松, metric: errorRate, comparator: lt, thresholdPercent: 2.0}",
                ""), StandardCharsets.UTF_8);

        Result r = runJvm(scen);
        assertEquals(0, r.code, "SLA 达标应退出 0，stderr: " + r.stderr);
    }

    /**
     * SLA 未达成 → 非零退出，且 stderr 说清是哪一条。
     *
     * <p>阈值设到 0% 以下不可能满足，所以必然未达成——这是确定性判据。
     */
    @Test
    void slaFailingExitsNonZeroAndNamesTheRule(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("baseurl.dat"), "http://127.0.0.1:9\n");
        Path jar = Path.of("").toAbsolutePath().resolve("bin/demo.jar");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(jar),
                "bin/demo.jar 不存在");

        Path scen = dir.resolve("fail.yaml");
        Files.writeString(scen, String.join("\n",
                "name: sla未达成",
                "script: {type: go, path: %s, name: com.bb_docs.hermitix.load.example.DemoScript}".formatted(
                        jar.toString().replace('\\', '/')),
                "pool: {users: 1, workers: {compose: 1, send: 1}}",
                "throttle: {mode: closed}",
                "rampup: {mode: all}",
                "run: {mode: iterations, iterations: 10}",
                "params: [{name: baseUrl, source: local, local: {file: baseurl.dat, strategy: sequential}}]",
                "sla:",
                "  - {name: 错误率必须为零, metric: errorRate, comparator: lt, thresholdPercent: 0.0}",
                ""), StandardCharsets.UTF_8);

        Result r = runJvm(scen);
        assertTrue(r.code != 0, "SLA 未达成必须非零退出，实得 " + r.code);
        assertTrue(r.stderr.contains("SLA 未达成"), "stderr 要说清原因: " + r.stderr);
        assertTrue(r.stderr.contains("错误率必须为零"),
                "要点名是哪条规则: " + r.stderr);
    }

    /**
     * "数据不足"不算失败：样本太少时无法判定，不能让它非零退出
     * （否则低负载场景永远过不了 CI——docs/06 M6 的语义）。
     */
    @Test
    void insufficientIsNotAFailure(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("baseurl.dat"), "http://127.0.0.1:9\n");
        Path jar = Path.of("").toAbsolutePath().resolve("bin/demo.jar");
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.isRegularFile(jar),
                "bin/demo.jar 不存在");

        Path scen = dir.resolve("insufficient.yaml");
        Files.writeString(scen, String.join("\n",
                "name: 数据不足",
                "script: {type: go, path: %s, name: com.bb_docs.hermitix.load.example.DemoScript}".formatted(
                        jar.toString().replace('\\', '/')),
                "pool: {users: 1, workers: {compose: 1, send: 1}}",
                "throttle: {mode: closed}",
                "rampup: {mode: all}",
                "run: {mode: iterations, iterations: 3}",
                "params: [{name: baseUrl, source: local, local: {file: baseurl.dat, strategy: sequential}}]",
                // P99 只有 3 个样本 → 数据不足(<10 不予判定)
                "sla:",
                "  - {name: 样本太少, metric: p99, comparator: lt, thresholdMs: 100}",
                ""), StandardCharsets.UTF_8);

        Result r = runJvm(scen);
        assertEquals(0, r.code, "数据不足不该让 CI 失败，stderr: " + r.stderr);
    }

    // ----  infra ----

    private record Result(int code, String stdout, String stderr) {
    }

    /** 在子进程里跑引擎：只有进程出口能验退出码。 */
    private static Result runJvm(Path scenario) throws Exception {
        Path root = null;
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("go.mod"))) {
                root = dir;
                break;
            }
            dir = dir.getParent();
        }
        assertTrue(root != null, "找不到仓库根");

        // P1 Maven 化:优先 java/target/classes(mvn 构建),回落 java/build(javac 流)。
        // P2:依赖 classpath 由 pom 的 dependency:build-classpath 导出到
        // java/target/test-classpath.txt——子进程与宿主同一份依赖集
        // (Jackson 等);文件不存在(纯 classes 直跑/旧 javac 流)时回落
        // thirdparty 目录按需追加。
        Path classes = Files.isDirectory(root.resolve("java/target/classes"))
                ? root.resolve("java/target/classes") : root.resolve("java/build");
        StringBuilder cp = new StringBuilder(classes.toString());
        Path cpFile = root.resolve("java/target/test-classpath.txt");
        if (Files.isRegularFile(cpFile)) {
            cp.append(java.io.File.pathSeparatorChar)
                    .append(Files.readString(cpFile, StandardCharsets.UTF_8).strip());
        } else {
            Path tp = root.resolve("java/thirdparty");
            if (Files.isDirectory(tp)) {
                for (Path p : (Iterable<Path>) Files.list(tp)
                        .filter(f -> f.toString().endsWith(".jar"))::iterator) {
                    cp.append(java.io.File.pathSeparatorChar).append(p);
                }
            }
        }

        ProcessBuilder pb = new ProcessBuilder(
                System.getProperty("java.home") + "/bin/java.exe",
                "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8",
                "-cp", cp.toString(), "com.bb_docs.hermitix.load.agent.Runner",
                scenario.toString());
        pb.directory(root.toFile());
        pb.redirectErrorStream(false);
        Process p = pb.start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        String err = new String(p.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        boolean done = p.waitFor(120, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(done, "子进程 120 秒内没退出");
        return new Result(p.exitValue(), out, err);
    }
}