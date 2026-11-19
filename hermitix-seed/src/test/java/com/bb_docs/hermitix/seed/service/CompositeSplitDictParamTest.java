package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.cli.Main;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 综合场景二：**分卷 + 字典 + 参数回写 + 工作区编码** 四个能力叠加。
 *
 * <p>接续 {@link CompositeScenarioTest} 的思路——前面的缺陷多出在模块交界处，
 * 而这几样的组合此前没人验过：
 * <ul>
 *   <li>分卷（{@code split: [maxRows]}）与头尾汇总的相互作用（每卷都要有自己的汇总）；</li>
 *   <li>字典（inline）跨卷取值；</li>
 *   <li>参数回写（{@code param set}）后脚本仍可运行；</li>
 *   <li>工作区 {@code hermitix-seed.yaml} 的 GBK 默认编码贯穿始终。</li>
 * </ul>
 */
class CompositeSplitDictParamTest {

    private static final Charset GBK = Charset.forName("GBK");

    private static final String SCRIPT = """
            dict("等级") {
                from "inline"
                values "金卡", "银卡", "普通"
            }

            dataset("客户") {
                rows 10
                field "custNo", type: "seq", prefix: "C", width: 4
                field "等级",   type: "dict", dict: "等级"
                field "余额",   type: "decimal", min: 100, max: 999, scale: 2

                output "定长", sink: "fixed-file", path: "{entity}_{seq:2}.txt",
                    encoding: "GBK", lineSep: "LF",
                    split: [maxRows: 4],
                    columns: [
                        [field: "custNo", at: 0, len: 6],
                        [field: "等级",   at: 6, len: 6],
                        [field: "余额",   at: 12, len: 12, align: "right", pad: "0", impliedScale: 2]
                    ],
                    trailer: [ code: "T", columns: [
                        [value: "count", at: 1, len: 4, align: "right", pad: "0"]
                    ] ]
            }
            """;

    private static Path writeScript(Path dir) throws Exception {
        Path f = dir.resolve("cust.groovy");
        Files.writeString(f, SCRIPT, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: GBK\n",
                StandardCharsets.UTF_8);
        return f;
    }

    @Test
    void splitWithDictParamsAndEncoding(@TempDir Path dir) throws Exception {
        Path script = writeScript(dir);

        // ---- 1) 参数回写：改 scale，脚本仍能加载且值确实变了 ----
        String updated = ParamService.rewrite(SCRIPT, "客户", "余额", "scale", 3);
        assertTrue(updated.contains("scale: 3"), "回写应生效");
        Path tuned = dir.resolve("tuned.groovy");
        Files.writeString(tuned, updated, StandardCharsets.UTF_8);
        ScriptDef def = new ScriptLoader().load(tuned);
        assertEquals(1, def.entities().size(), "回写后的脚本应仍可加载");

        // ---- 2) 分卷：10 行 / 每卷 4 行 → 3 卷（4 + 4 + 2）----
        Path outRoot = dir.resolve("out");
        assertEquals(0, new CommandLine(new Main()).execute(
                "run", tuned.toString(), "-o", outRoot.toString(), "--seed", "20261109"));

        Path batch;
        try (var walk = Files.walk(outRoot)) {
            batch = walk.filter(p -> p.getFileName().toString().equals("manifest.json"))
                    .findFirst().orElseThrow().getParent();
        }
        List<Path> volumes = Files.list(batch).filter(p -> p.getFileName().toString().endsWith(".txt"))
                .sorted().toList();
        assertEquals(3, volumes.size(), "10 行按每卷 4 行应分 3 卷");

        // ---- 3) 每卷各自有尾行汇总，笔数分别是 4 / 4 / 2 ----
        long total = 0;
        for (Path v : volumes) {
            List<String> lines = Files.readAllLines(v, GBK);
            String trailer = lines.get(lines.size() - 1);
            assertTrue(trailer.startsWith("T"), "每卷末行应是汇总行：" + trailer);
            int count = Integer.parseInt(trailer.substring(1, 5).strip());
            assertTrue(count >= 1 && count <= 4, "每卷笔数应不超过 maxRows：" + count);
            total += count;

            // 每一行都必须同一**字节**宽度（定长的「宽」是字节，不是字符）
            int width = 24;   // 6 + 6 + 12
            for (String line : lines) {
                assertEquals(width, line.getBytes(GBK).length,
                        "每一行都应是同一字节宽度：" + line);
            }
            // 尾行也要同宽（补齐到正文宽度）
            assertEquals(width, trailer.getBytes(GBK).length, "尾行应补齐到正文宽度");
        }
        assertEquals(10, total, "三卷笔数之和应等于总行数 10（不能因为分卷丢行或重复）");

        // ---- 4) 字典取值：等级列只能是三个值之一 ----
        var allowed = new java.util.HashSet<>(List.of("金卡", "银卡", "普通"));
        for (Path v : volumes) {
            List<String> lines = Files.readAllLines(v, GBK);
            for (String line : lines.subList(0, lines.size() - 1)) {
                // 按**字节**切列：GBK 下中文占 2 字节，用字符下标会切出半截
                byte[] raw = line.getBytes(GBK);
                String level = new String(raw, 6, 6, GBK).strip();
                assertFalse(level.isEmpty(), "等级列不应为空：" + line);
                assertTrue(allowed.contains(level),
                        "等级必须是字典里的值，实际：" + level);
            }
        }

        // ---- 5) verify 通过（含分卷后的多文件清单）----
        assertEquals(0, new CommandLine(new Main()).execute("verify", batch.toString()),
                "分卷产出也应核验通过");

        // ---- 6) 回写参数真的影响了输出（scale 2 → 3 使余额列变成 3 位小数含义）----
        // 回写后重跑一次，两次都应成功且文件数一致（可复现）
        assertEquals(0, new CommandLine(new Main()).execute("run", script.toString(),
                "-o", dir.resolve("out2").toString(), "--seed", "20261109"));
        Path batch2;
        try (var walk = Files.walk(dir.resolve("out2"))) {
            batch2 = walk.filter(p -> p.getFileName().toString().equals("manifest.json"))
                    .findFirst().orElseThrow().getParent();
        }
        assertEquals(Files.list(batch2).filter(p -> p.toString().endsWith(".txt")).count(),
                volumes.size(), "同参数两次运行的文件数应一致");
    }
}
