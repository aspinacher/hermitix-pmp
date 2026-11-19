package com.bb_docs.hermitix.seed.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 同一份注册表**连续跑两次**：第二次必须与第一次逐字节一致。
 *
 * <p>CLI 每次运行都是新进程，天然测不到这个问题；而 Web 服务端长期持有
 * 一份 {@code GeneratorRegistry}/{@code SinkRegistry} 并反复创建
 * {@code RunService}——若有静态或共享状态在第一次运行后被污染，
 * 第二次就会漂，而且只在服务端出现（本地 CLI 复现不了）。
 *
 * <p>载荷刻意挑**最容易残留状态**的部件：取值池、字典注册表、分卷编号的
 * 起算、{@code check:} 重掷路径。
 */
class RepeatedRunIsolationTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 10, 9, 0, 0);

    private static final String SCRIPT = """
            dict("等级") {
                from "inline"
                values "金卡", "银卡", "铜卡"
            }
            dataset("订单") {
                rows 300
                field "orderNo", type: "seq", prefix: "OD", width: 6
                field "custNo",  type: "seq", prefix: "C", width: 5
                field "金额",   type: "decimal", min: 1, max: 9999, scale: 2
                field "等级",   type: "dict", dict: "等级"
                field "证件",   type: "idcard",
                    check: [regex: "[0-9]{17}[0-9X]"]
                output "定长", sink: "fixed-file", path: "订单_{seq}.txt",
                    lineSep: "LF",
                    split: [maxRows: 100],
                    columns: [
                        [field: "orderNo", at: 0,  len: 8],
                        [field: "custNo",  at: 8,  len: 6],
                        [field: "金额",    at: 14, len: 10, align: "right", pad: "0",
                            impliedScale: 2],
                        [field: "等级",    at: 24, len: 4],
                        [field: "证件",    at: 28, len: 18]
                    ]
            }
            """;

    /** 一份注册表、连跑三次，每跑一次都比对一个文件的 sha256。 */
    @Test
    void repeatedRunsOnSameRegistriesAreByteIdentical(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("复跑.groovy");
        Files.writeString(scriptFile, SCRIPT, StandardCharsets.UTF_8);

        // 关键：注册表只建一次，之后每次 run 都复用它（Web 服务端就是这样）
        var generators = com.bb_docs.hermitix.seed.service.DefaultPlugins.generators();
        var sinks = com.bb_docs.hermitix.seed.service.DefaultPlugins.sinks();

        String first = null;
        for (int i = 1; i <= 3; i++) {
            RunResult r = new RunService(generators, sinks).run(
                    new com.bb_docs.hermitix.seed.script.ScriptLoader().load(scriptFile),
                    new RunOptions(Map.of(), 20261110L, dir.resolve("out" + i), null, NOW,
                            scriptFile.toString(), null));
            assertTrue(r.files().size() > 1, "分卷应产出多个文件：" + r.files());
            String sha = sha256(r.files().get(0));
            if (first == null) {
                first = sha;
            } else {
                assertEquals(first, sha, "第 " + i + " 次运行与第 1 次不一致——"
                        + "共享状态在运行间被污染了");
            }
        }
    }

    /** 不同输出目录也应同源：输出路径不同不改变内容本身。 */
    @Test
    void differentOutputDirsDoNotChangeContent(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("异目录.groovy");
        Files.writeString(scriptFile, SCRIPT, StandardCharsets.UTF_8);

        var generators = com.bb_docs.hermitix.seed.service.DefaultPlugins.generators();
        var sinks = com.bb_docs.hermitix.seed.service.DefaultPlugins.sinks();
        var def = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(scriptFile);

        RunResult a = new RunService(generators, sinks)
                .run(def, new RunOptions(Map.of(), 7L, dir.resolve("a"), null, NOW,
                        scriptFile.toString(), null));
        RunResult b = new RunService(generators, sinks)
                .run(def, new RunOptions(Map.of(), 7L, dir.resolve("b"), null, NOW,
                        scriptFile.toString(), null));

        assertEquals(a.files().size(), b.files().size(), "文件数应一致");
        for (int i = 0; i < a.files().size(); i++) {
            assertEquals(sha256(a.files().get(i)), sha256(b.files().get(i)),
                    "第 " + i + " 个文件内容应一致（只换输出目录）");
        }
    }

    private static String sha256(Path f) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(f)));
    }
}
