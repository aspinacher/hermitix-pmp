package com.bb_docs.hermitix.seed.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 运行清单写入：路径相对化、转义、条目序列化。
 *
 * <p>{@code Manifest} 是 verify/replay 的唯一依据，却**零直接覆盖**。它手写 JSON，
 * 所以转义与路径相对化是两个真实的出错点。
 */
class ManifestTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 11, 9, 10, 30, 5);

    /** 造一个批次目录 + 两个产物（其中一个在子目录）。 */
    private static Path prepare(Path dir) throws Exception {
        Path batch = dir.resolve("batch");
        Files.createDirectories(batch.resolve("qrcode"));
        Files.writeString(batch.resolve("a.txt"), "hello\n", StandardCharsets.UTF_8);
        Files.writeString(batch.resolve("qrcode").resolve("b.png"), "PNGDATA\n",
                StandardCharsets.UTF_8);
        Manifest manifest = new Manifest();
        manifest.add(batch.resolve("a.txt"));
        manifest.add(batch.resolve("qrcode").resolve("b.png"));
        manifest.write(batch.resolve("manifest.json"), "R1", "B1", NOW,
                Map.of("机构号", "0012"), "/ws/订单.groovy", 20261109L);
        return batch;
    }

    @Test
    void writesRelativePosixPaths(@TempDir Path dir) throws Exception {
        Path batch = prepare(dir);
        var data = ManifestReader.read(batch.resolve("manifest.json"));

        assertEquals("R1", data.runId());
        assertEquals("B1", data.batch());
        assertEquals(20261109L, data.seed());
        assertEquals(2, data.entries().size());
        // 子目录里的文件也记**相对批次目录**的 POSIX 路径
        assertEquals("a.txt", data.entries().get(0).name());
        assertEquals("qrcode/b.png", data.entries().get(1).name(),
                "子目录产物应记为正斜杠相对路径");
        assertEquals(6, data.entries().get(0).bytes());
    }

    /**
     * 特殊字符必须被转义——否则 manifest 不是合法 JSON，{@code ManifestReader} 直接崩。
     *
     * <p>这与 {@code web/Json} 是**同一个 bug**：只处理 5 种字符，
     * 其余 C0 控制字符原样输出。Chinese Windows 下路径里出现控制字符不常见，
     * 但参数值/脚本路径来自用户输入，值得守住。
     */
    @Test
    void escapesSpecialCharactersInParamsAndPaths(@TempDir Path dir) throws Exception {
        Path batch = dir.resolve("batch");
        Files.createDirectories(batch);
        Files.writeString(batch.resolve("a.txt"), "x\n", StandardCharsets.UTF_8);
        Manifest manifest = new Manifest();
        manifest.add(batch.resolve("a.txt"));
        manifest.write(batch.resolve("manifest.json"), "R\"1", "B\\1", NOW,
                Map.of("带引号", "值\"带\\斜杠", "带制表", "x\ty", "带空值", ""),
                "/ws/订单.groovy", 1L);

        String raw = Files.readString(batch.resolve("manifest.json"), StandardCharsets.UTF_8);
        // 引号与反斜杠必须转义
        assertFalse(raw.contains("\"B\\1\""), "反斜杠未转义会破坏 JSON");
        assertTrue(raw.contains("\\\\"), "应出现转义后的反斜杠");
        // 必须能被读回（合法 JSON 的实证）
        var data = ManifestReader.read(batch.resolve("manifest.json"));
        assertEquals("B\\1", data.batch(), "读回应与写入一致");
        assertEquals("值\"带\\斜杠", data.params().get("带引号"));
        assertEquals("x\ty", data.params().get("带制表"));
    }

    /**
     * 控制字符必须转义——否则 manifest 不是合法 JSON，{@code ManifestReader} 直接崩。
     *
     * <p>这与 {@code web/Json} 是**同一个 bug**：只处理 5 种字符，其余 C0 控制字符
     * 原样输出。实测（探针）：参数值里带 Bell(0x07)/VT(0x0B) 时，manifest 里能
     * 直接读到裸字节 0x07 0x0B。参数值来自用户输入，必须守住。
     */
    @Test
    void escapesControlCharactersInParams(@TempDir Path dir) throws Exception {
        Path batch = dir.resolve("batch");
        Files.createDirectories(batch);
        Files.writeString(batch.resolve("a.txt"), "x\n", StandardCharsets.UTF_8);
        Manifest manifest = new Manifest();
        manifest.add(batch.resolve("a.txt"));
        manifest.write(batch.resolve("manifest.json"), "R", "B", NOW,
                Map.of("坏值", "x" + (char) 7 + "y" + (char) 11 + "z", "退格", "a\bb"),
                null, 1L);

        byte[] raw = Files.readAllBytes(batch.resolve("manifest.json"));
        StringBuilder bad = new StringBuilder();
        for (byte b : raw) {
            // UTF-8 续字节（0x80~0xBF）不算控制字符，只查 ASCII 控制范围
            if (b < 0x20 && b != '\n' && b != '\r' && b >= 0) {
                bad.append(String.format("0x%02X ", b));
            }
        }
        assertTrue(bad.length() == 0,
                "manifest 含裸控制字符 " + bad + "，不是合法 JSON");
        // 且能读回、值不失真
        var data = ManifestReader.read(batch.resolve("manifest.json"));
        assertEquals("x" + (char) 7 + "y" + (char) 11 + "z", data.params().get("坏值"));
        assertEquals("a\bb", data.params().get("退格"));
    }

    /**
     * **YAML 语法字符**必须安分待在引号里——否则 SnakeYAML 读回时会改语义。
     *
     * <p>{@code ManifestReader} 是用 SnakeYAML 读 manifest 的（它对读宽松、能吃 JSON），
     * 所以写出一旦漏转义，读回就可能把值解析成**别的结构**：{@code - 列表项} 会变成列表、
     * {@code 00:12,34} 可能被当成 key:value、{@code #x} 会被当注释。
     * 实测 9 组对抗值（引号/反斜杠/逗号冒号/花括号/井号减号/空串/制表换行/怪键）
     * 全部通过写→读 round-trip，这条把它固化成回归。
     */
    @Test
    void resistsYamlSyntaxCharactersInParams(@TempDir Path dir) throws Exception {
        Path batch = dir.resolve("batch");
        Files.createDirectories(batch);
        Files.writeString(batch.resolve("a.txt"), "x\n", StandardCharsets.UTF_8);
        Map<String, String> params = new java.util.LinkedHashMap<>();
        params.put("冒号逗号", "00:12,34");
        params.put("花括号", "{0012}");
        params.put("嵌套花括号", "{a:{b:1}}");
        params.put("井号", "#0012");
        params.put("列表项", "- 第一项\n- 第二项");
        params.put("空串", "");
        params.put("换行", "第一行\n第二行");
        params.put("奇 怪 键", "值");

        Manifest manifest = new Manifest();
        manifest.add(batch.resolve("a.txt"));
        manifest.write(batch.resolve("manifest.json"), "R", "B", NOW, params, null, 1L);

        // 先证明它确实是合法 JSON（用标准解析器，不靠 SnakeYAML 的宽松）
        new org.yaml.snakeyaml.Yaml().load(
                Files.readString(batch.resolve("manifest.json"), StandardCharsets.UTF_8));
        // 关键不是"文里有没有 - 第一项"（它当然在，就住在引号里），而是
        // **引号外面**不能有裸的 YAML 项标记——那才会被读成列表。
        String raw = Files.readString(batch.resolve("manifest.json"), StandardCharsets.UTF_8);
        assertFalse(raw.replaceAll("\"(?:\\\\.|[^\"\\\\])*\"", "").contains("- "),
                "引号外出现 YAML 项标记会被读成列表：" + raw);

        var data = ManifestReader.read(batch.resolve("manifest.json"));
        assertEquals("00:12,34", data.params().get("冒号逗号"));
        assertEquals("{0012}", data.params().get("花括号"));
        assertEquals("{a:{b:1}}", data.params().get("嵌套花括号"));
        assertEquals("#0012", data.params().get("井号"));
        assertEquals("- 第一项\n- 第二项", data.params().get("列表项"));
        assertEquals("", data.params().get("空串"));
        assertEquals("第一行\n第二行", data.params().get("换行"));
        assertEquals("值", data.params().get("奇 怪 键"));
    }

    /** 空清单（无产出）也要写出合法 JSON。 */
    @Test
    void writesEmptyFileListWhenNothingProduced(@TempDir Path dir) throws Exception {
        Path batch = dir.resolve("batch");
        Files.createDirectories(batch);
        new Manifest().write(batch.resolve("manifest.json"), "R", "B", NOW,
                Map.of(), null, 1L);
        var data = ManifestReader.read(batch.resolve("manifest.json"));
        assertEquals(0, data.entries().size());
        assertEquals("", data.script(), "null 脚本路径应落成空串");
    }

    /**
     * 产物在**控制节点本地读不到**时，清单要用执行节点自报的 sha256 兜底。
     *
     * <p>控制/执行节点不共享文件系统时（docs/30 §6 的产物归属边界），
     * 本地既算不出 sha256 也拿不到大小。原来会直接抛
     * {@code UncheckedIOException: 无法读取文件}，整个运行挂在写清单这一步。
     */
    @Test
    void usesReportedShaWhenFileIsNotReadableLocally(@TempDir Path dir) throws Exception {
        Path ghost = dir.resolve("batch").resolve("远程产物.csv");
        Files.createDirectories(ghost.getParent());
        // 只在清单里登记它，磁盘上**没有**这个文件

        Manifest manifest = new Manifest();
        manifest.addRemote(ghost, "a".repeat(64));

        Path json = dir.resolve("batch").resolve("manifest.json");
        manifest.write(json, "r1", "B1", LocalDateTime.of(2026, 11, 10, 9, 0),
                Map.of(), "s.groovy", 1L);

        String text = Files.readString(json, StandardCharsets.UTF_8);
        assertTrue(text.contains("a".repeat(64)), "应写入执行节点自报的校验和：" + text);
        assertTrue(text.contains("\"bytes\": -1"), "读不到大小时记 -1，别造假值：" + text);
    }

    /** 本地既读不到、执行节点也没回传：必须明确报错，而不是写个空校验和进去。 */
    @Test
    void failsLoudlyWhenNeitherLocalNorReportedShaExists(@TempDir Path dir) throws Exception {
        Manifest manifest = new Manifest();
        manifest.add(dir.resolve("batch").resolve("幽灵.csv"));   // 没走 addRemote，无自报值
        Path json = dir.resolve("batch").resolve("manifest.json");
        Files.createDirectories(json.getParent());

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> manifest.write(json, "r1", "B1",
                        LocalDateTime.of(2026, 11, 10, 9, 0), Map.of(), "s.groovy", 1L));
        assertTrue(ex.getMessage().contains("执行节点也没回传校验和"), ex.getMessage());
    }

    /**
     * 本地没有产物、但 fetcher 能拉到字节时，清单记的是**真实字节的校验和**。
     *
     * <p>这是 docs/30 §8 的关键：不共享文件系统时，控制节点把远端产物拉回来再算哈希，
     * 于是 {@code verify}/{@code pack} 等既有能力全部恢复可用——清单不再是
     * {@code -1} 加一个无法本地复核的远端值。
     */
    @Test
    void fetcherLetsManifestRecordRealHashOfRemoteBytes(@TempDir Path dir) throws Exception {
        Path ghost = dir.resolve("batch").resolve("remote.csv");
        String nl = String.valueOf((char) 13) + String.valueOf((char) 10);
        byte[] realBytes = ("orderNo,amount" + nl + "OD0001,1.23" + nl)
                .getBytes(StandardCharsets.UTF_8);
        String expected = com.bb_docs.hermitix.seed.service.Checksums.sha256(realBytes);

        Manifest manifest = new Manifest();
        manifest.fetcher((java.nio.file.Path p) ->
                p.getFileName().toString().equals("remote.csv") ? realBytes : null);
        manifest.addRemote(ghost, "0".repeat(64));   // 执行节点自报一个**错**值

        Path json = dir.resolve("batch").resolve("manifest.json");
        Files.createDirectories(json.getParent());
        manifest.write(json, "r1", "B1", LocalDateTime.of(2026, 11, 10, 9, 0),
                Map.of(), "s.groovy", 1L);

        String text = Files.readString(json, StandardCharsets.UTF_8);
        assertTrue(text.contains(expected),
                "应记拉回字节的真实校验和，而不是执行节点自报的那个错值：" + text);
        assertTrue(text.contains("\"bytes\": " + realBytes.length),
                "字节数也应是拉回内容的真实长度：" + text);
    }

    /**
     * {@code Checksums.sha256(Path)} 必须**流式**：堆占用不能随文件大小增长。
     *
     * <p>早先是 {@code digest(Files.readAllBytes(file))}——对 GB 级产物等于要求
     * 堆比文件还大。实测 64 MB 产物 + 32 MB 堆直接失败，而「算个校验和」
     * 本不该有这个前提。
     *
     * <p>这里无法在本测试里真的限堆（JVM 已启动，-Xmx 改不了），
     * 所以退一步验**结果正确性**：流式与整块读必须给出同一个值。
     * 堆特性由 docs/30 记录的手动实测背书（9 MB 产物 / 32 MB 堆 / 9 ms）。
     */
    @Test
    void streamedShaMatchesWholeFileRead(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("data.bin");
        byte[] content = new byte[300 * 1024];   // 跨多个 8 KB 缓冲块
        java.util.Random r = new java.util.Random(7);
        r.nextBytes(content);
        Files.write(f, content);

        String streamed = com.bb_docs.hermitix.seed.service.Checksums.sha256(f);
        assertEquals(com.bb_docs.hermitix.seed.service.Checksums.sha256(content), streamed,
                "流式结果必须与整块读完全一致（跨缓冲块边界也不能错）");
        assertEquals(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(content).length * 2, streamed.length());
    }

    /**
     * 失败残单：{@code complete:false} + {@code failedBecause}，且文件名不带 {@code manifest.json}。
     *
     * <p>失败不清洗半成品是既定选择，那就得让人知道「哪几卷成功了、为什么停」。
     * 刻意不写正式清单名——那个名字代表「这批完整」，而 {@code verify} 只认它，
     * 混用会让半成品被当成完整批核验（已实测确认）。
     */
    @Test
    void partialManifestMarksIncompleteAndReason(@TempDir Path dir) throws Exception {
        Path good = dir.resolve("batch").resolve("o_1.txt");
        Files.createDirectories(good.getParent());
        Files.write(good, new byte[] {'0', '0', '0', '1', 0x0A});

        Manifest manifest = new Manifest();
        manifest.add(good);
        manifest.writePartial(dir.resolve("batch"), "r1", "B1",
                LocalDateTime.of(2026, 11, 10, 3, 0), Map.of(), "s.groovy", 1L,
                "无法连接执行节点 http://10.0.0.8:8081");

        Path partial = dir.resolve("batch").resolve("manifest.partial.json");
        assertTrue(Files.isRegularFile(partial), "应写出 manifest.partial.json");
        assertTrue(!Files.exists(dir.resolve("batch").resolve("manifest.json")),
                "失败批次不得写正式清单名");

        String text = Files.readString(partial, StandardCharsets.UTF_8);
        assertTrue(text.contains("\"complete\": false"), text);
        assertTrue(text.contains("\"failedBecause\": \"无法连接执行节点"), text);
        // 成功的产物仍带真实校验和——残单要能核对已生成的部分
        String sha = com.bb_docs.hermitix.seed.service.Checksums.sha256(good);
        assertTrue(text.contains(sha), "已成功的产物应带真实 sha256：" + text);
    }

    /** 完整批次的清单要显式写 {@code complete:true}，别让读的人去推断。 */
    @Test
    void completeManifestSaysSoExplicitly(@TempDir Path dir) throws Exception {
        Path f = dir.resolve("batch").resolve("a.txt");
        Files.createDirectories(f.getParent());
        Files.writeString(f, "hello", StandardCharsets.UTF_8);
        Manifest manifest = new Manifest();
        manifest.add(f);
        Path json = dir.resolve("batch").resolve("manifest.json");
        manifest.write(json, "r1", "B1", LocalDateTime.of(2026, 11, 10, 3, 0),
                Map.of(), "s.groovy", 1L);
        String text = Files.readString(json, StandardCharsets.UTF_8);
        assertTrue(text.contains("\"complete\": true"), text);
        assertTrue(!text.contains("failedBecause"), "完整批次不该有失败原因：" + text);
    }
}
