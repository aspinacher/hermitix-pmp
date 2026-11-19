package com.bb_docs.hermitix.seed.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MainTest {

    /** {@link #capture} 跑完的退出码，供断言读（避免每个用例各写一遍管道）。 */
    private static int lastCode;

    @Test
    void runCommandProducesBatchWithFiles(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("客户造数.groovy");
        Files.writeString(script, """
                dataset("客户") {
                    rows 5
                    field "custNo", type: "seq", prefix: "C", width: 4
                    output "客户表", sink: "csv", path: "{entity}.csv"
                }
                """, StandardCharsets.UTF_8);

        Path outRoot = dir.resolve("out");
        int code = new CommandLine(new Main())
                .execute("run", script.toString(), "-o", outRoot.toString(), "--seed", "7");
        assertEquals(0, code);

        try (Stream<Path> walk = Files.walk(outRoot)) {
            List<String> files = walk.filter(Files::isRegularFile)
                    .map(p -> p.getFileName().toString()).toList();
            assertTrue(files.contains("客户.csv"), files.toString());
            assertTrue(files.contains("manifest.json"), files.toString());
        }
    }

    @Test
    void previewCommandPrintsRowsWithoutWritingFiles(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("对账.groovy");
        Files.writeString(script, """
                dataset("对账") {
                    rows 3
                    field "orderNo", type: "seq", prefix: "OD", width: 6
                    output "对账文件", sink: "fixed-file", path: "{entity}.txt", encoding: "GBK",
                        columns: [ [field: "orderNo", at: 0, len: 8] ]
                }
                """, StandardCharsets.UTF_8);

        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        java.io.PrintStream original = System.out;
        int code;
        try {
            System.setOut(new java.io.PrintStream(buffer, true, StandardCharsets.UTF_8));
            code = new CommandLine(new Main()).execute("preview", script.toString(), "-n", "2");
        } finally {
            System.setOut(original);
        }

        assertEquals(0, code);
        String out = buffer.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("OD000001"), out);
        assertTrue(out.contains("OD000002"), out);
        assertFalse(out.contains("OD000003"), "预览应只输出前 2 行：" + out);
    }

    @Test
    void checkCommandPassesOnValidScript(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("ok.groovy");
        Files.writeString(script, """
                dataset("客户") {
                    rows 3
                    field "custNo", type: "seq", prefix: "C", width: 4
                }
                """, StandardCharsets.UTF_8);
        assertEquals(0, new CommandLine(new Main()).execute("check", script.toString()));
    }

    @Test
    void checkCommandFailsOnBadScript(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("bad.groovy");
        Files.writeString(script, """
                dataset("订单") {
                    rows 3
                    field "custId", type: "ref", from: "不存在的实体", field: "x", by: "oneToOne"
                }
                """, StandardCharsets.UTF_8);
        assertEquals(1, new CommandLine(new Main()).execute("check", script.toString()));
    }

    @Test
    void verifyAndReplayRoundTrip(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("t") {
                    rows 3
                    field "a", type: "seq", prefix: "C", width: 4
                    output "o", sink: "csv", path: "{entity}.csv"
                }
                """, StandardCharsets.UTF_8);
        Path outRoot = dir.resolve("out");
        assertEquals(0, new CommandLine(new Main())
                .execute("run", script.toString(), "-o", outRoot.toString(), "--seed", "7"));

        Path batchDir;
        try (Stream<Path> walk = Files.walk(outRoot)) {
            batchDir = walk.filter(p -> p.getFileName().toString().equals("manifest.json"))
                    .findFirst().orElseThrow().getParent();
        }

        assertEquals(0, new CommandLine(new Main()).execute("verify", batchDir.toString()));
        // replay 要带 -w：清单里的脚本路径按道理必须在工作区内（防篡改），
        // 而本测试的脚本在临时目录，故显式把该目录声明为工作区。
        assertEquals(0, new CommandLine(new Main())
                .execute("replay", batchDir.toString(), "-o", dir.resolve("replay").toString(),
                        "-w", dir.toString()));
    }

    @Test
    void paramSetAndGet(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("客户.groovy");
        Files.writeString(script, """
                dataset("客户") {
                    rows 3
                    field "年龄", type: "int", min: 1, max: 100
                }
                """, StandardCharsets.UTF_8);

        assertEquals(0, new CommandLine(new Main()).execute(
                "param", "set", script.toString(), "客户", "年龄", "max", "200"),
                "param set 应成功");
        assertTrue(Files.readString(script, StandardCharsets.UTF_8).contains("max: 200"),
                "脚本里的值应被替换");

        assertEquals(0, new CommandLine(new Main()).execute(
                "param", "get", script.toString(), "客户", "年龄"), "param get 应成功");
    }

    @Test
    void previewAppliesWorkspaceEncoding(@TempDir Path dir) throws Exception {
        // 工作区配置 GBK；脚本的定长输出**不写** encoding，靠配置提供
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: GBK\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("s.groovy");
        Files.writeString(script, """
                dataset("客户") {
                    rows 2
                    field "名称", type: "const", value: "张三"
                    output "文件", sink: "fixed-file", path: "{entity}.txt", lineSep: "LF",
                        columns: [ [field: "名称", at: 0, len: 8] ]
                }
                """, StandardCharsets.UTF_8);

        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        java.io.PrintStream original = System.out;
        int code;
        try {
            System.setOut(new java.io.PrintStream(buffer, true, StandardCharsets.UTF_8));
            code = new CommandLine(new Main()).execute("preview", script.toString(),
                    "-w", dir.toString(), "-n", "1");
        } finally {
            System.setOut(original);
        }

        assertEquals(0, code);
        String out = buffer.toString(StandardCharsets.UTF_8);
        // GBK 下「张三」= 4 字节，宽 8 → 补 4 个空格；若误用 UTF-8（6 字节）只会补 2 个
        assertTrue(out.contains("张三    "),
                "预览应按工作区配置的 GBK 计算字节宽度与填充：" + out);
    }

    @Test
    void helpReturnsZero() {
        assertEquals(0, new CommandLine(new Main()).execute("--help"));
    }

    /**
     * {@code plugin list} 必须按工作区的白名单判定可用性。
     *
     * <p>此前它调用 {@code load(dirs, gens, sinks)} 三参重载，即
     * {@code PluginPolicy.allowAll()}——配置了 enforceWhitelist 也照常显示「[可用]」，
     * 而真正 run 时却被跳过。诊断信息与真实行为相反，比没有诊断更糟。
     * 另外它此前也不列内置插件，用户看到的清单是不完整的。
     */
    @Test
    void pluginListHonorsWhitelistAndShowsBuiltins(@TempDir Path dir) throws Exception {
        Path plugins = dir.resolve(".hermitix-seed/plugins");
        Files.createDirectories(plugins);
        Path jar = plugins.resolve("demo.jar");
        String json = "{\"id\":\"com.example.demo\",\"name\":\"示例插件\",\"version\":\"1.0.0\","
                + "\"hermitix-seedApi\":\"1.x\",\"entrypoints\":[\"com.example.plugin.TestPluginGenerator\"]}";
        try (var zip = new java.util.zip.ZipOutputStream(Files.newOutputStream(jar))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("META-INF/hermitix/plugin.json"));
            zip.write(json.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            String name = "com/example/plugin/TestPluginGenerator.class";
            try (var in = com.example.plugin.TestPluginGenerator.class.getResourceAsStream("/" + name)) {
                zip.putNextEntry(new java.util.zip.ZipEntry(name));
                zip.write(in.readAllBytes());
                zip.closeEntry();
            }
        }
        Path yaml = dir.resolve("hermitix-seed.yaml");

        // 白名单是别的 id → 应显示跳过，而不是「可用」
        Files.writeString(yaml, """
                encoding: UTF-8
                plugins:
                  enforceWhitelist: true
                  whitelist:
                    - com.other.notmine
                """, StandardCharsets.UTF_8);
        String skipped = capture("plugin", "list", "-w", dir.toString());
        assertTrue(skipped.contains("[跳过]"), "白名单外的插件应显示跳过：" + skipped);
        assertFalse(skipped.contains("[可用] 示例插件"), "不得仍显示可用：" + skipped);
        assertTrue(skipped.contains("com.example.demo"), "跳过原因应带上插件 id");

        // 放进白名单 → 应显示可用；内置插件一并列出
        Files.writeString(yaml, """
                encoding: UTF-8
                plugins:
                  enforceWhitelist: true
                  whitelist:
                    - com.example.demo
                """, StandardCharsets.UTF_8);
        String allowed = capture("plugin", "list", "-w", dir.toString());
        assertTrue(allowed.contains("[可用] 示例插件"), "白名单内应显示可用：" + allowed);
        assertTrue(allowed.contains("[内置]"), "内置插件也应列出，清单才完整：" + allowed);
    }

    /**
     * 跑一次 CLI 并把 stdout 收回来；退出码同时记在 {@link #lastCode} 供需要的用例读。
     *
     * <p>**stderr 也一并收进同一个缓冲**：运维类信息（{@code --verbose} 的失败详情、
     * 插件跳过提示）按规范走 stderr，只换 stdout 会一条都捕不到——
     * 于是断言静默失败（实测踩过：断言 verbose 输出时明明有内容却捕不到）。
     */
    /** stdout 与 stderr **分开**捕获（合并的那种分不出警告该去哪条流）。 */
    private static String[] captureSplit(String... args) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
        java.io.PrintStream originalOut = System.out;
        java.io.PrintStream originalErr = System.err;
        try {
            System.setOut(new java.io.PrintStream(out, true, StandardCharsets.UTF_8));
            System.setErr(new java.io.PrintStream(err, true, StandardCharsets.UTF_8));
            lastCode = new CommandLine(new Main()).execute(args);
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
        return new String[] {out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8)};
    }

    /**
     * **`run` 要把静态警告打出来**——此前完全不过 {@code ScriptValidator}。
     *
     * <p>实测：脚本带 {@code seq.cycle}/{@code str.charset} 两个虚构参数，
     * {@code check} 报 2 条 SC06 警告，而 `run` 只打印批次目录、字都不提。
     * 而 `run` 才是用户与 CI 真正会跑的命令（CLAUDE.md：CI 跑的是 run）。
     *
     * <p>断言三件事：① 警告出现了；② 退出码仍是 0（只警告不判败）；
     * ③ {@code --json} 时走 **stderr**——stdout 要留给机器读的输出，
     * 往它掺人话正是早先 {@code --verbose} 犯过的错。
     */
    @Test
    void runSurfacesStaticWarningsButKeepsExitCodeZero(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("t") {
                    rows 3
                    field "a", type: "seq", prefix: "C", width: 4, cycle: true
                    output "o", sink: "csv", path: "o.csv"
                }
                """, StandardCharsets.UTF_8);
        Path outRoot = dir.resolve("out");

        String[] split = captureSplit("run", script.toString(),
                "-o", outRoot.toString());
        assertTrue(split[0].contains("SC06"), "run 应打印静态警告：" + split[0]);
        assertEquals(0, lastCode, "有警告也不该改退出码");

        // 干净脚本：一个字都不加（否则每次 run 都带噪声）
        Path clean = dir.resolve("clean.groovy");
        Files.writeString(clean, """
                dataset("t") {
                    rows 3
                    field "a", type: "seq", prefix: "C", width: 4
                    output "o", sink: "csv", path: "o.csv"
                }
                """, StandardCharsets.UTF_8);
        String[] cleanSplit = captureSplit("run", clean.toString(),
                "-o", dir.resolve("out2").toString());
        assertFalse(cleanSplit[0].contains("警告"),
                "干净脚本不该被打扰：" + cleanSplit[0]);

        // --json：警告去 stderr，stdout 不掺人话
        String[] jsonSplit = captureSplit("run", script.toString(),
                "-o", dir.resolve("out3").toString(), "--json");
        assertFalse(jsonSplit[0].contains("SC06"),
                "--json 时 stdout 不该掺人话（要留给机器读）：" + jsonSplit[0]);
        assertTrue(jsonSplit[1].contains("SC06"),
                "--json 时警告应走 stderr：" + jsonSplit[1]);
        assertEquals(0, lastCode, "--json 也不该改退出码");
    }

    private static String capture(String... args) {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        java.io.PrintStream original = System.out;
        java.io.PrintStream originalErr = System.err;
        try {
            System.setOut(new java.io.PrintStream(buffer, true, StandardCharsets.UTF_8));
            System.setErr(new java.io.PrintStream(buffer, true, StandardCharsets.UTF_8));
            lastCode = new CommandLine(new Main()).execute(args);
        } finally {
            System.setOut(original);
            System.setErr(originalErr);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    /**
     * {@code --passwordEnv} 指向**未设置的变量**时必须直接说明，而不是伪装成密码错。
     *
     * <p>实测：变量名拼错/没 export 时，{@code System.getenv} 静默返回 null，
     * 带着空密码去连库，最终报 "Wrong user name or password"——与「密码确实写错」
     * 一字不差。用户会去查数据库密码，真正的问题却在环境变量上。
     */
    @Test
    void unsetPasswordEnvIsReportedAsSuchNotAsBadPassword() {
        String missing = "HERMITIX_DEFINITELY_NOT_SET_" + System.nanoTime();
        assertNull(System.getenv(missing), "前置条件：该环境变量必须真的不存在");

        picocli.CommandLine cmd = new picocli.CommandLine(new Main());
        // 与 main() 一致地装异常处理器：否则 picocli 自己返回 1 并打栈，
        // 测的就不是用户真正看到的行为
        cmd.setExecutionExceptionHandler((ex, commandLine, parseResult) -> {
            System.err.println("运行失败：" + ex.getMessage());
            return 2;
        });
        java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
        java.io.PrintStream prevErr = System.err;
        try {
            System.setErr(new java.io.PrintStream(all, true, StandardCharsets.UTF_8));
            int code = cmd.execute("infer", "--type", "db",
                    "--url", "jdbc:h2:mem:probe_" + System.nanoTime(),
                    "--user", "sa", "--passwordEnv", missing, "--table", "t");
            assertEquals(2, code);
        } finally {
            System.setErr(prevErr);
        }
        String out = all.toString(StandardCharsets.UTF_8);


        assertTrue(out.contains("环境变量 " + missing), "应点明是哪个变量未设置：" + out);
        assertTrue(out.contains("变量名"), "应说明 --passwordEnv 要的是变量名：" + out);
        assertFalse(out.toLowerCase().contains("wrong user name"),
                "不得退化成「密码错误」：" + out);
    }

    /**
     * {@code --rows} 非正数必须给出**带参数名**的提示。
     *
     * <p>实测 {@code preview -n -3} 抛的是 JDK 内部的 {@code Illegal Capacity: -3}，
     * 既不提参数名也不像人话；{@code -n 0} 则静默输出 0 行看着像成功。
     * 两者都该在参数边界挡住。{@code diff} 共用同一个 {@code --rows}，一并覆盖。
     */
    @Test
    void nonPositiveRowsIsRejectedWithParameterName(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("rows.groovy"), """
                dataset("客户") {
                    rows 5
                    field "custNo", type: "seq", prefix: "C", width: 4
                    output "csv", sink: "csv", path: "a.csv"
                }
                """, StandardCharsets.UTF_8);

        for (String bad : new String[] {"-3", "0"}) {
            picocli.CommandLine cmd = new picocli.CommandLine(new Main());
            cmd.setExecutionExceptionHandler((ex, cl, pr) -> {
                System.err.println("运行失败：" + ex.getMessage());
                return 2;
            });
            java.io.ByteArrayOutputStream err = new java.io.ByteArrayOutputStream();
            java.io.PrintStream prev = System.err;
            try {
                System.setErr(new java.io.PrintStream(err, true, StandardCharsets.UTF_8));
                int code = cmd.execute("preview", dir.resolve("rows.groovy").toString(), "-n", bad);
                assertEquals(2, code, "-n " + bad + " 应被拒");
            } finally {
                System.setErr(prev);
            }
            String out = err.toString(StandardCharsets.UTF_8);
            assertTrue(out.contains("--rows"), "提示应点名是哪个参数：" + out);
            assertTrue(!out.contains("Illegal Capacity"), "不得泄漏 JDK 内部报错：" + out);
        }
    }

    /**
     * {@code unpack} 不带 {@code -o} 时，默认目录名不能是**隐藏目录**。
     *
     * <p>归档叫 {@code .zip} 时，点在第 0 位——那是「隐藏文件」的点，不是扩展名分隔符。
     * 原样返回会解出 {@code .zip} 这个隐藏目录，用户 ls 看不见，之后打包还可能
     * 被当成垃圾扫进去。无扩展名的 {@code noext} 同理。
     */
    @Test
    void unpackDefaultDirNameIsNeverHidden(@TempDir Path dir) throws Exception {
        Path zip = dir.resolve("pack.zip");
        Files.writeString(dir.resolve("a.txt"), "hello", StandardCharsets.UTF_8);
        // 借用 PackService 造一个真包，保证 unpack 能过校验
        com.bb_docs.hermitix.seed.service.PackService.pack(dir, zip);

        // 不传 -o 时默认目录按 **进程 CWD** 解析（Java NIO 缓存 user.dir，
        // 运行中改属性无效），所以解包必然落在仓库根。这里在断言后**及时清理**，
        // 否则每次跑测试都会留下 .zip-unpacked/ 之类的残目录。
        try {
            for (String arc : new String[] {".zip", "noext"}) {
                Path archive = dir.resolve(arc);
                shutil(zip, archive);
                Path unpacked = Path.of(arc + "-unpacked");
                picocli.CommandLine cmd = new picocli.CommandLine(new Main());
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                java.io.PrintStream prev = System.out;
                try {
                    System.setOut(new java.io.PrintStream(out, true, StandardCharsets.UTF_8));
                    int code = cmd.execute("unpack", archive.toString());
                    assertEquals(0, code, arc + " 应能解包");
                } finally {
                    System.setOut(prev);
                }
                String printed = out.toString(StandardCharsets.UTF_8);
                assertTrue(printed.contains(arc + "-unpacked"),
                        "默认目录名应可感知（" + arc + "-unpacked），实际：" + printed);
                assertTrue(Files.isDirectory(unpacked),
                        arc + " 应解到 " + unpacked + "，实际打印：" + printed);
                deleteTree(unpacked);
            }
        } finally {
            deleteTree(Path.of(".zip-unpacked"));
            deleteTree(Path.of("noext-unpacked"));
        }
    }

    private static void deleteTree(Path root) throws Exception {
        if (!Files.exists(root)) {
            return;
        }
        try (var walk = Files.walk(root)) {
            for (Path p : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }

    /**
     * {@code check --json} 必须输出**严格 JSON**，带错误码（docs/14 §6 的 CI 契约）。
     *
     * <p>我第一版用 SnakeYAML dump——它是 JSON 超集，产出的却是 YAML，
     * {@code jq}/{@code JSON.parse} 直接拒识。那等于给了个假开关：
     * 用户以为在跟机器对话，其实拿到的是给人看的缩进文本。
     *
     * <p>这里不引 JSON 库（项目刻意避免第二个 JSON 实现，见 {@code web/Json} 的注释），
     * 改用两条结构性判据钉住"这是 JSON 不是 YAML"：
     * 整串以 {@code {} 开头、且键都带引号——YAML 流式输出是 {@code script: bad}
     * 这种裸键，两者一眼可分。
     */
    @Test
    void checkJsonOutputIsStrictJsonWithErrorCode(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("bad.groovy");
        Files.writeString(script, """
                dataset("d") {
                    rows 1
                    field "a", type: "不存在的生成器"
                }
                """, StandardCharsets.UTF_8);

        String out = capture("check", "--json", script.toString());
        assertEquals(1, lastCode, "有错误就应返回 1（CI 靠退出码判成败）");

        // JSON 而非 YAML：整串是对象、键带引号
        assertTrue(out.startsWith("{"), "输出应是 JSON 对象而非 YAML 裸键：" + out);
        assertTrue(out.contains("\"code\":"), "键应带引号（YAML 是 code: 这样）：" + out);
        assertTrue(out.contains("\"HERMITIX-SEED-SC05\""), "应带上错误码供 CI 分类：" + out);
        assertTrue(out.contains("\"level\":\"error\""), out);
        assertTrue(out.contains("未注册的生成器类型"), out);
    }

    /** 通过时 {@code --json} 输出 {@code ok:true}、issues 为空、退出码 0。 */
    @Test
    void checkJsonOutputOnSuccess(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("ok.groovy");
        Files.writeString(script, """
                dataset("d") {
                    rows 1
                    field "a", type: "seq"
                    output "o", sink: "csv"
                }
                """, StandardCharsets.UTF_8);

        String out = capture("check", "--json", script.toString());
        assertEquals(0, lastCode);
        assertTrue(out.startsWith("{"), out);
        assertTrue(out.contains("\"ok\":true"), out);
        assertTrue(out.contains("\"issues\":[]"), out);
    }

    /**
     * {@code run --verbose} 在失败时必须给出运维那一档信息（docs/14 §5）：
     * 批次目录、残单、可复现的命令。
     *
     * <p>这些数据一直都在（残单里记着 script/seed/params），只是失败路径上
     * 一行都没打：实测原先只输出「运行失败：…」，运维无从知道产物落在哪、
     * 更不知道该用什么命令重跑。
     */
    @Test
    void verboseFailureReportsBatchDirAndRetryCommand(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("必败.groovy");
        Files.writeString(script, """
                dataset("d") {
                    rows 3
                    field "x", type: "int", min: 10, max: 20,
                        check: [min: 100, onFail: "error"]
                    output "o", sink: "csv", path: "d.csv"
                }
                """, StandardCharsets.UTF_8);
        Path outRoot = dir.resolve("out");

        // 不带开关：只应有那一行失败原因，不该刷一堆运维细节
        String plain = capture("run", script.toString(), "-o", outRoot.toString(),
                "--seed", "7");
        assertEquals(1, lastCode);
        assertFalse(plain.contains("批次目录"), "默认不该打运维细节：" + plain);

        // 带开关：批次目录 + 残单 + 复现命令三者齐备
        String verbose = capture("run", "--verbose", script.toString(), "-o", outRoot.toString(),
                "--seed", "7");
        assertTrue(verbose.contains("批次目录"), verbose);
        assertTrue(verbose.contains("manifest.partial.json"), verbose);
        assertTrue(verbose.contains("复现命令"), verbose);
        assertTrue(verbose.contains("--seed 7"), "复现命令要带上种子：" + verbose);
        assertTrue(verbose.contains(script.toString()), "复现命令要带上脚本路径：" + verbose);
    }

    /**
     * 配置阶段就失败时，{@code --verbose} 不许把**别的运行**的目录指给用户。
     *
     * <p>早先它去扫产出根、挑一个带残单的目录——那是历史遗留物，
     * 而本次运行根本没建批次。用户照提示去翻那个目录的残单，
     * 看到的与自己的失败毫无关系。实测踩过（连跑四条用例都指向同一旧目录）。
     */
    @Test
    void verboseDoesNotPointAtAnotherRunsBatchDir(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("ok.groovy");
        Files.writeString(script, """
                dataset("d") {
                    rows 2
                    field "a", type: "seq"
                    output "o", sink: "csv"
                }
                """, StandardCharsets.UTF_8);

        // 先成功跑一次，制造一个"会骗人的"既有批次目录
        assertEquals(0, new CommandLine(new Main())
                .execute("run", script.toString(), "-o", dir.resolve("out").toString()));

        // 再故意让配置阶段失败：--executor 的节点 id 不存在
        String out = capture("run", "--verbose", "--executor", "node:没有这个节点",
                script.toString(), "-o", dir.resolve("out2").toString());
        assertEquals(1, lastCode);
        assertTrue(out.contains("失败详情"), out);
        assertTrue(out.contains("本次运行未创建"),
                "没跑到生成就别指批次目录：" + out);
        assertFalse(out.matches("(?s).*批次目录：.*manifest.partial.json.*"),
                "不得把别的目录的残单指给用户：" + out);
    }

    /**
     * {@code run --json} 失败时必须是**诚实的失败**（{@code ok:false}），且带错误码。
     *
     * <p>我第一版按"异常里抽得到错误码吗"推断 {@code ok}，结果运行失败
     * 但引擎抛的是裸 IllegalStateException 时，输出 {@code ok:true, errors:0}——
     * 比没有 --json 更糟：CI 拿它判成败会被骗，而退出码至少是对的。
     * 这条钉住"ok 反映真实成败"，并把 UNKNOWN 兜底码也钉住。
     */
    @Test
    void runJsonReportsHonestFailureWithCode(@TempDir Path dir) throws Exception {
        Path script = dir.resolve("必败.groovy");
        Files.writeString(script, """
                dataset("d") {
                    rows 3
                    field "x", type: "int", min: 10, max: 20,
                        check: [min: 100, onFail: "error"]
                    output "o", sink: "csv"
                }
                """, StandardCharsets.UTF_8);

        String out = capture("run", "--json", script.toString(),
                "-o", dir.resolve("out").toString());
        assertEquals(1, lastCode, "失败就该返回非 0");

        assertTrue(out.contains("\"ok\":false"), "失败必须如实报 ok:false：" + out);
        assertFalse(out.contains("\"ok\":true"), "不许把失败报成成功：" + out);
        // 引擎抛裸异常时抽不到具体码，但也要有码——CI 的 switch 不能落空
        assertTrue(out.contains("HERMITIX-SEED-"),
                "失败应带错误码（哪怕是 UNKNOWN 兜底）：" + out);
        assertTrue(out.contains("小于下限"), "message 要留住，人才知道为什么：" + out);
    }

    /**
     * **静态错误**导致的失败必须给出精确码，而不是一律 UNKNOWN。
     *
     * <p>{@code ScriptValidator} 本来就有 SC/REL/SINK/DICT 系列码，只有 {@code check}
     * 用它——而 CI 主路径是 {@code run}。所以失败时先问校验器要码。
     *
     * <p>反面同样重要：**运行期**失败不许被套个静态码。校验器只覆盖静态问题，
     * 真·运行期失败仍归 UNKNOWN——假分类比 UNKNOWN 更糟（CI 会按错的分支处理）。
     */
    @Test
    void runJsonClassifiesStaticFailuresPrecisely(@TempDir Path dir) throws Exception {
        Path staticBad = dir.resolve("静态错.groovy");
        Files.writeString(staticBad, """
                dataset("d") {
                    rows 1
                    field "a", type: "不存在的生成器"
                    output "o", sink: "csv"
                }
                """, StandardCharsets.UTF_8);
        String out1 = capture("run", "--json", staticBad.toString());
        assertTrue(out1.contains("HERMITIX-SEED-SC05"),
                "静态错误应给出校验器的精确码：" + out1);

        Path runtimeBad = dir.resolve("运行期错.groovy");
        Files.writeString(runtimeBad, """
                dataset("d") {
                    rows 3
                    field "x", type: "int", min: 10, max: 20,
                        check: [min: 100, onFail: "error"]
                    output "o", sink: "csv"
                }
                """, StandardCharsets.UTF_8);
        String out2 = capture("run", "--json", runtimeBad.toString());
        assertTrue(out2.contains("HERMITIX-SEED-UNKNOWN"),
                "运行期失败不该被套静态码：" + out2);
        assertFalse(out2.contains("HERMITIX-SEED-SC"),
                "运行期失败不许伪装成静态错误：" + out2);
    }

    /**
     * 自动判别的**歧义**必须说出来。
     *
     * <p>早先 "try fixed，炸了再 delimited"。定长对分隔文件常常也成立
     * （各行字节数一致时它不炸），于是给出错答案且不吭声：
     * 实测重复 3 行的 {@code 1,2} 被判成「行宽 3 字节、1 列」，逗号被吞进整列。
     *
     * <p>这里不断言"必须判成 delimited"——定长文件含一致性逗号时也会被
     * delimited 误判，两个方向都会错。断言的是：**歧义被提示**，
     * 且提示里带上分隔符与列数（用户据此自己能判）。
     */
    @Test
    void inferAutoMentionsAmbiguityBetweenFixedAndDelimited(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("同内容.csv");
        Files.writeString(sample, "1,2\n1,2\n1,2\n", StandardCharsets.UTF_8);

        String out = capture("infer", sample.toString());
        assertTrue(out.contains("定长文件"), out);
        assertTrue(out.contains("分隔文件"), "歧义必须提示：" + out);
        // 提示必须可操作：带上分隔符名、列数、以及怎么重试。
        // 只断言"含分隔文件字样"太松——任何一句含这个词的废话都能过
        // （实测注入一句无信息量的提示，测试确实没红）
        assertTrue(out.matches("(?s).*分隔符 \\S.*"), "提示要带出分隔符本身：" + out);
        assertTrue(out.contains("2 列") || out.contains("2列"),
                "提示要说清按分隔解释有几列：" + out);
        assertTrue(out.contains("--type delimited"), "要告诉用户怎么重试：" + out);
        assertTrue(out.contains("注意"), "要让人一眼看出这是提示而非结论：" + out);

        // 反证：真空长文件不该被这句骚扰
        Path fixed = dir.resolve("真定长.txt");
        Files.writeString(fixed, "0001AB\n0002CD\n0003EF\n", StandardCharsets.UTF_8);
        String quiet = capture("infer", fixed.toString());
        assertFalse(quiet.contains("分隔文件"), "真空长不该提示歧义：" + quiet);
    }

    /**
     * **歧义必须写进草稿文件**，不能只打在一句会滚过去的 stdout 上。
     *
     * <p>实测病根（2026-11-11）：CSV 样例 {@code 0001,张三} 三行走 auto，
     * stdout 有歧义提示，但 {@code -o} 写出的草稿是**定长那一版**
     * （还把逗号当成了数据、反推出 3 列），文件里一字未提。
     * 用户过几天回来 run 的是这个文件，看不到任何痕迹——
     * 照它跑出来的产物与原始样例格式完全不同。
     *
     * <p>顺带这条也钉住显式 {@code --type fixed} 的边界：用户已表态
     * "这就是定长"，不该被塞一句歧义注。
     */
    @Test
    void inferDraftRecordsFormatAmbiguity(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("ambiguous.csv");
        Files.writeString(sample, "0001,张三\n0002,李四\n0003,王五\n", StandardCharsets.UTF_8);
        Path draft = dir.resolve("draft.groovy");

        capture("infer", sample.toString(), "-o", draft.toString());
        String text = Files.readString(draft, StandardCharsets.UTF_8);
        assertTrue(text.contains("格式歧义"), "草稿须记录格式歧义：" + text);
        assertTrue(text.contains("分隔文件") && text.contains("--type delimited"),
                "歧义注须说清该怎么重新生成：" + text);
        // 首行仍应是身份说明，注插在它之后（不破坏可读性）
        assertTrue(text.startsWith("// hermitix-seed 反推草稿"), text);
        // 注必须是注释，不能破坏脚本可加载
        assertTrue(new com.bb_docs.hermitix.seed.script.ScriptLoader()
                        .load(draft).entities().size() == 1,
                "带歧义注的草稿仍应可加载");

        // 反证：真空长样例的草稿不该被塞歧义注
        Path trulyFixed = dir.resolve("真定长.txt");
        Files.writeString(trulyFixed, "0001AB\n0002CD\n0003EF\n", StandardCharsets.UTF_8);
        Path cleanDraft = dir.resolve("clean.groovy");
        capture("infer", trulyFixed.toString(), "-o", cleanDraft.toString());
        assertFalse(Files.readString(cleanDraft, StandardCharsets.UTF_8).contains("格式歧义"),
                "真空长样例不该有歧义注");
    }

    /**
     * 显式 {@code --type fixed} 时**不写**歧义注——用户已经表态了。
     *
     * <p>这是 {@link #inferDraftRecordsFormatAmbiguity} 的另一半：
     * 只对 auto 判别提示，别把用户明确指定的东西又怀疑一遍。
     */
    @Test
    void explicitFixedTypeDoesNotAnnotateAmbiguity(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("ambiguous.csv");
        Files.writeString(sample, "0001,张三\n0002,李四\n0003,王五\n", StandardCharsets.UTF_8);
        Path draft = dir.resolve("explicit.groovy");

        String out = capture("infer", sample.toString(), "--type", "fixed",
                "-o", draft.toString());
        assertFalse(out.contains("也能解释"),
                "显式 --type fixed 不该再提示歧义：" + out);
        assertFalse(Files.readString(draft, StandardCharsets.UTF_8).contains("格式歧义"),
                "显式 --type fixed 的草稿不该带歧义注");
    }

    /**
     * {@code diff} 遇到分隔样例：**走真比对**（docs/26 §14 选项 A 落地后），
     * 不再是「提示一下就按定长比」。
     *
     * <p>本测试钉的是**分流正确**：分隔样例 + 脚本有 csv 输出 → 走分隔路径并打印
     * 「样例类型：分隔文件」；而脚本只有定长输出时，应明确说「没有 csv 输出」
     * （而不是拿定长去比分隔样例，那会报一串「列数不同」让人一头雾水）。
     */
    @Test
    void diffUsesDelimitedPathForDelimitedSample(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("样例.csv");
        Files.writeString(sample, "C0001,张三,10.00\nC0002,李四,99.99\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("x") {
                    rows 2
                    field "custNo", type: "seq", prefix: "C", width: 4
                    field "name", type: "name"
                    field "amount", type: "decimal", min: "10.00", max: "99.99", scale: 2
                    output "表", sink: "csv", path: "x.csv"
                }
                """, StandardCharsets.UTF_8);

        String out = capture("diff", sample.toString(), script.toString());
        assertTrue(out.contains("分隔文件"), "应走分隔比对路径：" + out);
        assertTrue(out.contains("比对"), "应给出比对结论：" + out);
    }

    /** 分隔样例但脚本只有定长输出：明确说「没有 csv 输出」，不拿定长去乱比。 */
    @Test
    void diffExplainsMissingCsvOutputForDelimitedSample(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("样例.csv");
        Files.writeString(sample, "aa,bb\ncc,dd\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("x") {
                    rows 2
                    field "a", type: "seq", width: 4
                    output "f", sink: "fixed-file", path: "x.txt",
                        columns: [[field: "a", at: 0, len: 4]]
                }
                """, StandardCharsets.UTF_8);

        String out = capture("diff", sample.toString(), script.toString());
        assertTrue(out.contains("csv 输出") || out.contains("没有 csv"),
                "应说明脚本没有 csv 输出：" + out);
    }

    /** 反证：真空长样例不该被这句骚扰。 */
    @Test
    void diffIsSilentForGenuineFixedSample(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("真定长.txt");
        Files.writeString(sample, "0001\n0002\n0003\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("x") {
                    rows 3
                    field "a", type: "seq", width: 4
                    output "f", sink: "fixed-file", path: "x.txt",
                        columns: [[field: "a", at: 0, len: 4]]
                }
                """, StandardCharsets.UTF_8);

        String quiet = capture("diff", sample.toString(), script.toString());
        assertFalse(quiet.contains("分隔文件"), "真空长不该提示：" + quiet);
    }

    /**
     * 脚本输出带表头（csv 的 {@code header: true}）而样例不带：diff 要把这件事说出来。
     *
     * <p>产物首行会是字段名，与样例形态不同；此前 diff 只字不提，直接「比对通过」。
     */
    @Test
    void diffMentionsHeaderOptionDifference(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("样例.csv");
        Files.writeString(sample, "C0001,100.00\nC0002,99.50\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("x") {
                    rows 2
                    field "custNo", type: "const", value: "C0001"
                    field "amount", type: "const", value: "100.00"
                    output "表", sink: "csv", path: "x.csv", header: true
                }
                """, StandardCharsets.UTF_8);

        String out = capture("diff", sample.toString(), script.toString());
        assertTrue(out.contains("表头"), "应提示表头不一致：" + out);
    }

    /**
     * CLI 的 {@code infer --type excel} 入口要有端到端用例。
     *
     * <p>用户敲的是**命令行**，不是库类。此前 Excel / JSON / DB 三条分支一个端到端用例都没有
     * （只有库层的正确率评测 {@code TableInferAccuracyTest} 与 delimited 的 CLI 用例）：
     * 参数名拼错、打印格式变了、草稿没写出来，都不会红。
     */
    @Test
    void inferExcelPrintsColumnsAndWritesDraft(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("客户.xlsx");
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook workbook =
                     new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            org.apache.poi.ss.usermodel.Sheet sheet = workbook.createSheet("S");
            org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("custNo");
            header.createCell(1).setCellValue("age");
            org.apache.poi.ss.usermodel.Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("C0001");
            row.createCell(1).setCellValue(31);
            try (java.io.OutputStream out = Files.newOutputStream(sample)) {
                workbook.write(out);
            }
        }
        Path draft = dir.resolve("草稿.groovy");

        String out = capture("infer", "--type", "excel", sample.toString(),
                "-o", draft.toString());

        assertEquals(0, lastCode, out);
        assertTrue(out.contains("类型：Excel"), out);
        assertTrue(out.contains("custNo"), out);
        String text = Files.readString(draft, StandardCharsets.UTF_8);
        assertTrue(text.contains("field \"custNo\", type: \"str\""), text);
        assertTrue(text.contains("field \"age\", type: \"int\""), text);
    }

    /** {@code infer --type json}：同样要打印列并写出可加载的草稿。 */
    @Test
    void inferJsonPrintsColumnsAndWritesDraft(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("客户.json");
        Files.writeString(sample, """
                [{"custNo":"C0001","age":31}]
                """, StandardCharsets.UTF_8);
        Path draft = dir.resolve("草稿.groovy");

        String out = capture("infer", "--type", "json", sample.toString(),
                "-o", draft.toString());

        assertEquals(0, lastCode, out);
        assertTrue(out.contains("类型：JSON"), out);
        assertTrue(out.contains("custNo"), out);
        String text = Files.readString(draft, StandardCharsets.UTF_8);
        assertTrue(text.contains("field \"custNo\", type: \"str\""), text);
        assertTrue(text.contains("field \"age\", type: \"int\""), text);
    }

    /**
     * {@code infer --type db}：连库反推，要打印主键与列，并写出草稿。
     *
     * <p>用 H2 内存库（测试依赖里有 H2；命令行运行时 H2 不在包内——
     * 那条路面向的是 MySQL 等真库，与本用例无关）。
     */
    @Test
    void inferDbPrintsPrimaryKeyAndWritesDraft(@TempDir Path dir) throws Exception {
        String url = "jdbc:h2:mem:cli_db_" + System.nanoTime() + ";DB_CLOSE_DELAY=-1";
        try (java.sql.Connection connection = java.sql.DriverManager.getConnection(url, "sa", "");
             java.sql.Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE "customer" (
                      "custNo" VARCHAR(16) PRIMARY KEY,
                      "age" INT
                    )
                    """);
            statement.execute("INSERT INTO \"customer\" VALUES ('C0001', 31)");
        }
        Path draft = dir.resolve("草稿.groovy");

        String out = capture("infer", "--type", "db", "--url", url, "--user", "sa",
                "--table", "customer", "-o", draft.toString());

        assertEquals(0, lastCode, out);
        assertTrue(out.contains("类型：数据库表 customer"), out);
        assertTrue(out.contains("主键：custNo"), out);
        String text = Files.readString(draft, StandardCharsets.UTF_8);
        assertTrue(text.contains("field \"custNo\", type: \"str\""), text);
        assertTrue(text.contains("field \"age\", type: \"int\""), text);
    }

    /**
     * {@code diff} 走 Excel 样例：按列比形态。
     *
     * <p>此前 diff 只有定长与分隔两条路（docs/26 §14 的能力缺口），
     * 反推 Excel 初稿后用户无路可走——这轮补上表格型那半。
     */
    @Test
    void diffComparesExcelSampleByColumn(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("样例.xlsx");
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook workbook =
                     new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            org.apache.poi.ss.usermodel.Sheet sheet = workbook.createSheet("S");
            org.apache.poi.ss.usermodel.Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("custNo");
            header.createCell(1).setCellValue("age");
            org.apache.poi.ss.usermodel.Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("C0001");
            row.createCell(1).setCellValue(31);
            try (java.io.OutputStream out = Files.newOutputStream(sample)) {
                workbook.write(out);
            }
        }
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("客户") {
                    rows 2
                    field "custNo", type: "seq", prefix: "C", width: 4
                    field "age", type: "int", min: 18, max: 60
                    output "表", sink: "excel", path: "客户.xlsx"
                }
                """, StandardCharsets.UTF_8);

        String out = capture("diff", sample.toString(), script.toString());
        assertEquals(0, lastCode, out);
        assertTrue(out.contains("样例类型：Excel"), out);
        assertTrue(out.contains("含表头"), out);
        assertTrue(out.contains("比对通过"), out);
    }

    /** {@code diff} 走 JSON 样例：按列比形态。 */
    @Test
    void diffComparesJsonSampleByColumn(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("样例.json");
        Files.writeString(sample, """
                [{"custNo":"C0001","age":31},{"custNo":"C0002","age":42}]
                """, StandardCharsets.UTF_8);
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("客户") {
                    rows 2
                    field "custNo", type: "seq", prefix: "C", width: 4
                    field "age", type: "int", min: 18, max: 60
                    output "报", sink: "json", path: "客户.json"
                }
                """, StandardCharsets.UTF_8);

        String out = capture("diff", sample.toString(), script.toString());
        assertEquals(0, lastCode, out);
        assertTrue(out.contains("样例类型：JSON"), out);
        assertTrue(out.contains("比对通过"), out);
    }

    /**
     * 脚本只有定长输出、样例是表格：要说清「没法比」，而不是让人对着
     * 「列数不同」猜。
     */
    @Test
    void diffExplainsWhenScriptHasNoTableOutput(@TempDir Path dir) throws Exception {
        Path sample = dir.resolve("样例.json");
        Files.writeString(sample, """
                [{"custNo":"C0001"}]
                """, StandardCharsets.UTF_8);
        Path script = dir.resolve("t.groovy");
        Files.writeString(script, """
                dataset("客户") {
                    rows 2
                    field "custNo", type: "seq", prefix: "C", width: 4
                    output "文件", sink: "fixed-file", path: "x.txt",
                        columns: [[field: "custNo", at: 0, len: 4]]
                }
                """, StandardCharsets.UTF_8);

        picocli.CommandLine cmd = new picocli.CommandLine(new Main());
        cmd.setExecutionExceptionHandler((ex, commandLine, parseResult) -> {
            System.err.println("运行失败：" + ex.getMessage());
            return 2;
        });
        java.io.ByteArrayOutputStream all = new java.io.ByteArrayOutputStream();
        java.io.PrintStream prevErr = System.err;
        int code;
        try {
            System.setErr(new java.io.PrintStream(all, true, StandardCharsets.UTF_8));
            code = cmd.execute("diff", sample.toString(), script.toString());
        } finally {
            System.setErr(prevErr);
        }
        String out = all.toString(StandardCharsets.UTF_8);

        assertEquals(2, code, out);
        assertTrue(out.contains("表格类输出"), "应说明没有可比对的表格输出：" + out);
    }

    private static void shutil(Path from, Path to) throws Exception {
        Files.copy(from, to);
    }
}
