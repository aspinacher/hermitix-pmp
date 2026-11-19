package com.bb_docs.hermitix.seed.examples;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.Issue;
import com.bb_docs.hermitix.seed.service.Replayer;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunResult;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.ScriptValidator;
import com.bb_docs.hermitix.seed.service.Verifier;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 示例工作区可跑性（docs/31 的最后一类交付：示例补全）：
 * 遍历 {@code examples/} 下每个工作区，真实跑 run + verify，断言产物非空。
 *
 * <p>价值：**示例腐烂比没有示例更糟**——用户按 README 跑出错误比看不到示例更伤。
 * 本测试把「示例能跑」变成机械事实；新增 sink/参数时同批补示例即可被它覆盖。
 *
 * <p>需外部服务的目录（kafka/redis）列入 {@link #EXTERNAL} 跳过——
 * 那些目录的 README 说明依赖，测试环境不保证服务在。
 */
class ExamplesTest {

    /** 需要外部 broker/实例的目录（测试环境没有，跳过；README 有说明）。 */
    private static final List<String> EXTERNAL = List.of("kafka", "redis", "sftp");

    @TempDir
    Path outRoot;

    @Test
    void everyRunableExampleProducesVerifiedArtifacts() throws Exception {
        Path root = Path.of("examples").toAbsolutePath().normalize();
        assertTrue(Files.isDirectory(root), "examples/ 目录应存在：" + root);

        List<Path> workspaces;
        try (var dirs = Files.list(root)) {
            workspaces = dirs.filter(Files::isDirectory)
                    .filter(d -> Files.isDirectory(d.resolve("scripts")))
                    .filter(d -> !EXTERNAL.contains(d.getFileName().toString()))
                    .sorted()
                    .toList();
        }
        assertFalse(workspaces.isEmpty(), "至少应有一个示例工作区");

        for (Path workspace : workspaces) {
            for (Path script : scriptsOf(workspace)) {
                runAndVerify(workspace, script);
            }
        }
    }

    private static List<Path> scriptsOf(Path workspace) throws IOException {
        try (var files = Files.list(workspace.resolve("scripts"))) {
            return files.filter(p -> p.toString().endsWith(".groovy"))
                    .sorted()
                    .toList();
        }
    }

    /** 跑一个脚本：静态校验 0 错误 → run → verify 通过 → 产物非空 → replay 一致。 */
    private void runAndVerify(Path workspace, Path script) throws Exception {
        String label = workspace.getFileName() + "/" + script.getFileName();
        WorkspaceConfig config = WorkspaceConfig.load(workspace);
        ScriptDef def = config.apply(new ScriptLoader().load(script));

        List<Issue> issues = new ScriptValidator(
                DefaultPlugins.generators(), DefaultPlugins.sinks()).validate(def);
        List<Issue> errors = issues.stream().filter(Issue::isError).toList();
        assertTrue(errors.isEmpty(), label + " 静态校验应 0 错误：" + errors);

        // post-processing 示例的 aes-encrypt 要走口令通道；产品支持
        // 「环境变量或 -D<同名> 兜底」，这里用后者（测试进程里没有环境变量可导）
        String previous = System.getProperty("HERMITIX_EXAMPLE_PWD");
        System.setProperty("HERMITIX_EXAMPLE_PWD", "example-pass");

        // 每个示例用独立输出根，互不遮挡（批次目录自带时间戳，本可共根；
        // 分开更便于失败时定位是哪个示例）
        Path out = outRoot.resolve(workspace.getFileName() + "_" + script.getFileName());
        try {
            RunResult result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                    .run(def, new RunOptions(Map.of(), 1L, out, null,
                            LocalDateTime.now(), script.toString(), null,
                            config.defaultEncoding()));
            checkArtifacts(label, workspace, script, result);
        } finally {
            if (previous == null) {
                System.clearProperty("HERMITIX_EXAMPLE_PWD");
            } else {
                System.setProperty("HERMITIX_EXAMPLE_PWD", previous);
            }
        }
    }

    private void checkArtifacts(String label, Path workspace, Path script, RunResult result)
            throws IOException {

        boolean dbOnly = Files.readString(script, StandardCharsets.UTF_8)
                .contains("sink: \"jdbc\"");
        if (dbOnly) {
            // JDBC 落库**不产文件**（库里就是产物，manifest.files 为空是既有语义）
            // ——断言「跑通 + 清单在」而不是「有文件」
            assertTrue(Files.isRegularFile(result.manifest()),
                    label + " jdbc 示例应写运行清单：" + result.manifest());
        } else {
            assertFalse(result.files().isEmpty(), label + " 应产出至少一个文件：" + result.files());
        }
        for (Path artifact : result.files()) {
            assertTrue(Files.isRegularFile(artifact), label + " 产物应是文件：" + artifact);
        }

        Path batchDir = result.batchDir();
        assertTrue(Verifier.verify(batchDir).ok(),
                label + " verify 应通过：" + batchDir);

        // replay：同脚本同种子再跑一遍应与原产物逐字节一致（复现性红线）
        Path replayDir = outRoot.resolve("replay_" + workspace.getFileName()
                + "_" + script.getFileName());
        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batchDir, replayDir, workspace);
        assertTrue(report.ok(), label + " replay 应一致：" + report.notes());
    }

    /** 占位：保持与其它测试一致的空跑注解（防 surefire 0 测试误判）。 */
    @Test
    void placeholder() {
        List<String> none = new ArrayList<>();
        assertTrue(none.isEmpty());
    }
}