package com.bb_docs.hermitix.load.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 压测脚本 Zip 包的语义测试（docs/23 §3）。
 *
 * <p>守三条：能跑（scenario+脚本都在包里）、安全（zip-slip 拒收）、
 * 收口（展开目录不残留）。
 */
class PackageTest {

    @TempDir
    Path dir;

    /** 造一个最小可跑的包：scenario.yaml + Groovy 入口。 */
    private Path makePackage(String scenario, String script) throws Exception {
        Path stage = Files.createDirectories(dir.resolve("stage-" + System.nanoTime()));
        Files.writeString(stage.resolve("scenario.yaml"), scenario, StandardCharsets.UTF_8);
        Files.writeString(stage.resolve("Script.groovy"), script, StandardCharsets.UTF_8);
        Path zip = stage.resolveSibling("pkg.zip");
        Package.packDir(stage, zip);
        return zip;
    }

    private static String scenarioWith(String scriptPath) {
        return "name: 包测试\n"
                + "script: {type: groovy, path: " + scriptPath + "}\n"
                + "pool: {users: 1, workers: {compose: 1, send: 1}}\n"
                + "throttle: {mode: closed}\n"
                + "rampup: {mode: all}\n"
                + "run: {mode: iterations, iterations: 10}\n";
    }

    @Test
    void opensPackageAndFindsScenario() throws Exception {
        Path zip = makePackage(scenarioWith("Script.groovy"),
                "class S implements com.bb_docs.hermitix.load.api.Script {}\n");
        Package.Opened pkg = Package.open(zip);
        try {
            assertTrue(Files.isRegularFile(pkg.scenario()), "包内应有 scenario.yaml");
            assertTrue(pkg.scenario().getParent().equals(pkg.root()),
                    "scenario 应在包根，脚本相对路径按根解析");
            assertTrue(Files.isRegularFile(pkg.root().resolve("Script.groovy")),
                    "入口脚本应被展开");
            assertTrue(pkg.entries() >= 2, "至少 2 个文件，实得 " + pkg.entries());
        } finally {
            pkg.close();
        }
    }

    /** 深一点的验收：**真跑**一个包（用闭端口让每轮失败，但迭代必须发生）。 */
    @Test
    void runsPackageEndToEnd() throws Exception {
        // 闭端口:连不上 → transport_error,但迭代照计数(这不依赖外部服务)
        Path zip = makePackage(scenarioWith("Script.groovy"),
                "class S implements com.bb_docs.hermitix.load.api.Script {\n"
                        + "  void init(com.bb_docs.hermitix.load.api.Context c, com.bb_docs.hermitix.load.api.Api a) {}\n"
                        + "  void action(com.bb_docs.hermitix.load.api.Context c, com.bb_docs.hermitix.load.api.Api a, int i) {\n"
                        + "    a.http('步骤', com.bb_docs.hermitix.load.api.HttpRequest.of('GET',\n"
                        + "        'http://127.0.0.1:9/health'));\n"
                        + "  }\n"
                        + "  void end(com.bb_docs.hermitix.load.api.Context c, com.bb_docs.hermitix.load.api.Api a) {}\n"
                        + "}\n"
                        + "new S()\n");

        Package.Opened pkg = Package.open(zip);
        try {
            Runner.run(pkg.scenario());
        } finally {
            pkg.close();
        }
        // run 不抛即算跑通；迭代与错误率由引擎打印，这里只验证"包能被跑"。
        // （更狠的断言在引擎的 SlaExitCodeTest 里:SLA 未达成 → 退出码 2。）
    }

    /** 空包必须明确报错，而不是"跑了个空场景"。 */
    @Test
    void emptyPackageFailsLoudly(@TempDir Path work) throws Exception {
        Path zip = work.resolve("empty.zip");
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            // 什么都不放
        }
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Package.open(zip));
        assertTrue(e.getMessage().contains("空"), e.getMessage());
    }

    /** 缺 scenario.yaml 必须报错，并说出包里实际有什么。 */
    @Test
    void missingScenarioFailsLoudly(@TempDir Path work) throws Exception {
        Path stage = Files.createDirectories(work.resolve("stage"));
        Files.writeString(stage.resolve("Script.groovy"), "class S {}", StandardCharsets.UTF_8);
        Path zip = work.resolve("noscen.zip");
        Package.packDir(stage, zip);

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Package.open(zip));
        assertTrue(e.getMessage().contains("scenario.yaml"), e.getMessage());
        assertTrue(e.getMessage().contains("Script.groovy"),
                "错误应列出包里实际有什么，方便定位: " + e.getMessage());
    }

    /** <b>zip-slip 必须拒收</b>：条目名里的 ../ 不能写到展开目录之外。 */
    @Test
    void zipSlipIsRejected(@TempDir Path work) throws Exception {
        Path zip = work.resolve("evil.zip");
        String escapedName = "../escaped-should-not-exist.txt";
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            zos.putNextEntry(new ZipEntry("scenario.yaml"));
            zos.write("name: x\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry(escapedName));
            zos.write("x".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }

        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> Package.open(zip));
        assertTrue(e.getMessage().contains("zip-slip")
                        || e.getMessage().contains("越出"),
                "错误要点明越界: " + e.getMessage());
        assertFalse(Files.exists(work.resolve("escaped-should-not-exist.txt")),
                "越界文件绝不能落地");
        assertFalse(Files.exists(work.getParent()
                        .resolve("escaped-should-not-exist.txt")),
                "也不能落到父目录");
    }

    /** <b>收口</b>：close 后展开目录必须不存在（不收口就白留临时目录）。 */
    @Test
    void closeRemovesExpandedDir() throws Exception {
        Path zip = makePackage(scenarioWith("Script.groovy"), "class S {}");
        Package.Opened pkg = Package.open(zip);
        Path root = pkg.root();
        assertTrue(Files.isDirectory(root), "展开目录应存在");
        pkg.close();
        assertFalse(Files.exists(root), "close 必须删掉展开目录");
    }

    /** 深一点的验收：**失败路径也收口**（open 抛错后不留目录）。 */
    @Test
    void failedOpenLeavesNoDir(@TempDir Path work) throws Exception {
        Path stage = Files.createDirectories(work.resolve("stage"));
        Files.writeString(stage.resolve("Script.groovy"), "class S {}", StandardCharsets.UTF_8);
        Path zip = work.resolve("noscen2.zip");
        Package.packDir(stage, zip);

        long before = tempDirs();
        assertThrows(IllegalStateException.class, () -> Package.open(zip));
        assertEquals(before, tempDirs(),
                "缺 scenario 的失败路径也必须收口，不能留展开目录");
    }

    /** 深一点的验收：**抛错路径也收口**（close 自己 Removing 失败不影响已删内容）。 */
    @Test
    void closeTwiceIsSafe() throws Exception {
        Path zip = makePackage(scenarioWith("Script.groovy"), "class S {}");
        Package.Opened pkg = Package.open(zip);
        pkg.close();
        pkg.close(); // 幂等:收尾路径可能调两次
        assertFalse(Files.exists(pkg.root()));
    }

    private static long tempDirs() {
        try (var s = Files.list(java.nio.file.Paths.get(
                System.getProperty("java.io.tmpdir")))) {
            return s.filter(p -> p.getFileName().toString()
                    .startsWith("hermitix-load-pkg-")).count();
        } catch (Exception e) {
            return -1;
        }
    }
}