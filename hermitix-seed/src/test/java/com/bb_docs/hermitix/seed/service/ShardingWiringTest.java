package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分片并行经 **RunService → CLI 参数** 的接线验证。
 *
 * <p>{@code Engine.generateSharded} 早先只有单测在用，生产路径（RunService / --shards）
 * 完全没有调用点——能力是「实现了但没接线」。这里守住接线：
 * 同一脚本配不同 shards，产物必须逐字节一致，且与串行相同。
 */
class ShardingWiringTest {

    private static final String SCRIPT = """
            dataset("客户") {
                rows 2000
                field "custNo", type: "seq", prefix: "C", width: 6
            }
            dataset("订单") {
                rows 6000
                field "orderNo", type: "seq", prefix: "OD", width: 8
                field "custNo",  type: "ref", from: "客户", field: "custNo", by: "mod(2000)"
                output "定长", sink: "fixed-file", path: "{entity}.txt",
                    encoding: "UTF-8", lineSep: "LF",
                    columns: [
                        [field: "orderNo", at: 0, len: 10],
                        [field: "custNo",  at: 10, len: 8]
                    ]
            }
            """;

    private static String sha256(Path f) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(Files.readAllBytes(f)));
    }

    private static Path runOnce(Path dir, Integer shards, String tag) throws Exception {
        Path scriptFile = dir.resolve("s.groovy");
        Files.writeString(scriptFile, SCRIPT, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n",
                StandardCharsets.UTF_8);
        RunResult result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(new ScriptLoader().load(scriptFile),
                        new RunOptions(Map.of(), 20261109L, dir.resolve(tag), null,
                                LocalDateTime.of(2026, 11, 9, 10, 0, 0),
                                scriptFile.toString(), shards));
        return result.batchDir().resolve("订单.txt");
    }

    @Test
    void shardedRunMatchesSerialByteForByte(@TempDir Path dir) throws Exception {
        Path serial = runOnce(dir, null, "serial");
        String expected = sha256(serial);

        for (int shards : new int[] {2, 4, 8}) {
            Path sharded = runOnce(dir, shards, "shard" + shards);
            assertEquals(expected, sha256(sharded),
                    "shards=" + shards + " 的产物应与串行逐字节一致");
            assertEquals(Files.size(serial), Files.size(sharded), "文件大小应一致");
        }
    }

    /** shards <= 1 时退回串行，不应报错。 */
    @Test
    void degenerateShardCountsFallBackToSerial(@TempDir Path dir) throws Exception {
        Path serial = runOnce(dir, null, "a");
        String expected = sha256(serial);
        for (int shards : new int[] {0, 1, -3}) {
            assertEquals(expected, sha256(runOnce(dir, shards, "s" + shards)),
                    "shards=" + shards + " 应等价于串行");
        }
    }

    /** 行号序列仍严格升序——分片不得打乱交付顺序。 */
    @Test
    void rowOrderStaysAscendingUnderSharding(@TempDir Path dir) throws Exception {
        Path file = runOnce(dir, 8, "order");
        try (var lines = Files.lines(file, StandardCharsets.UTF_8)) {
            long prev = -1;
            for (String line : (Iterable<String>) lines::iterator) {
                long no = Long.parseLong(line.substring(0, 10).trim().substring(2));
                assertTrue(no > prev, "行号必须严格升序：" + no + " 不大于 " + prev);
                prev = no;
            }
        }
    }

    /**
     * **大行数**下逐字节一致——单测的行数小，线程交错的机会也小。
     *
     * <p>上面那条用 2000/6000 行已能抓错，但分片是并发路径：只有行数够大、
     * ref 惰性求值的触发够多，交错才真的有机会露出来。这条把两个实体都拉到
     * 5000 行并配齐六类生成器，跑 4 组 shards 与串行比 sha256。
     *
     * <p>实测（2026-11-10，见 docs/27 §11）：5000 行 × seq/name/phone/idcard/
     * decimal/date × ref 惰性取另一实体，shards ∈ {1,2,4,8} 与串行**逐字节一致**。
     * 若哪天某个 K 不一致，先怀疑破坏了「生成函数必须纯」。
     */
    @Test
    void byteIdenticalAtScaleAcrossShardCounts(@TempDir Path dir) throws Exception {
        Path scriptFile = dir.resolve("大规模.groovy");
        Files.writeString(scriptFile, SCALE_SCRIPT, StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n",
                StandardCharsets.UTF_8);

        String serial = sha256(runScale(dir, scriptFile, null, "serial"));
        for (int shards : new int[] {1, 2, 4, 8}) {
            assertEquals(serial, sha256(runScale(dir, scriptFile, shards, "s" + shards)),
                    "shards=" + shards + " 在大行数下也必须与串行逐字节一致");
        }
    }

    private static final String SCALE_SCRIPT = """
            dataset("客户") {
                rows 5000
                field "custNo", type: "seq", prefix: "C", width: 6
                field "姓名", type: "name"
                field "手机", type: "phone"
                field "证件", type: "idcard"
            }
            dataset("订单") {
                rows 5000
                field "orderNo", type: "seq", prefix: "OD", width: 8
                field "custNo",  type: "ref", from: "客户", field: "custNo", by: "mod(5000)"
                field "金额", type: "decimal", min: 1, max: 9999, scale: 2
                field "日期", type: "date", from: "2026-01-01", to: "2026-12-31", format: "yyyyMMdd"
                output "o", sink: "csv", path: "订单.csv", header: true
            }
            """;

    private static Path runScale(Path dir, Path scriptFile, Integer shards, String tag)
            throws Exception {
        RunResult result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(new ScriptLoader().load(scriptFile),
                        new RunOptions(Map.of(), 20261110L, dir.resolve(tag), null,
                                LocalDateTime.of(2026, 11, 10, 8, 0, 0),
                                scriptFile.toString(), shards));
        return result.batchDir().resolve("订单.csv");
    }
}
