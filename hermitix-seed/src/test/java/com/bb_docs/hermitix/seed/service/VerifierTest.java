package com.bb_docs.hermitix.seed.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 产物核验：既查「清单里的文件被改没改」，也查「磁盘上是不是多出了文件」。
 */
class VerifierTest {

    /** 造一个批次目录：manifest.json + 一个内容与清单一致的文件。 */
    private static Path batch(Path dir, String sha) throws Exception {
        Path b = dir.resolve("batch");
        Files.createDirectories(b);
        Files.writeString(b.resolve("data.txt"), "hello\n");
        Files.writeString(b.resolve("manifest.json"), """
                {
                  "runId": "r1",
                  "files": [
                    {"name": "data.txt", "bytes": 6, "sha256": "%s"}
                  ]
                }
                """.formatted(sha));
        return b;
    }

    private static String sha256(Path f) throws Exception {
        return Checksums.sha256(f);
    }

    @Test
    void passesWhenFileMatchesManifest(@TempDir Path dir) throws Exception {
        Path b = batch(dir, "placeholder");
        // 用真实校验和重写清单
        String real = sha256(b.resolve("data.txt"));
        Files.writeString(b.resolve("manifest.json"), """
                {"runId":"r1","files":[{"name":"data.txt","bytes":6,"sha256":"%s"}]}
                """.formatted(real));

        Verifier.Report report = Verifier.verify(b);
        assertTrue(report.ok(), () -> report.results().toString());
    }

    /** 文件被改动 → 必须抓出校验和不符。 */
    @Test
    void catchesModifiedFile(@TempDir Path dir) throws Exception {
        Path b = batch(dir, "0".repeat(64));
        Verifier.Report report = Verifier.verify(b);
        assertFalse(report.ok());
        assertTrue(report.results().stream().anyMatch(r -> r.detail().contains("校验和不符")),
                () -> report.results().toString());
    }

    /**
     * **磁盘上多出清单里没有的文件 → 必须算核验失败。**
     *
     * <p>早先只核验清单列出的文件，于是把 manifest.json 的某个条目删掉就能让
     * {@code verify} 报「通过」——而那违背了 docs/05 §6 的承诺
     * 「确认拿到的数据就是当初生成的那批、且未被篡改」。
     */
    @Test
    void catchesFileMissingFromManifest(@TempDir Path dir) throws Exception {
        Path b = batch(dir, "0".repeat(64));
        // 修正清单让已列的那个文件通过，但磁盘上另有一个没列进清单的文件
        String real = sha256(b.resolve("data.txt"));
        Files.writeString(b.resolve("manifest.json"), """
                {"runId":"r1","files":[{"name":"data.txt","bytes":6,"sha256":"%s"}]}
                """.formatted(real));
        Files.writeString(b.resolve("extra.txt"), "塞进来的\n");

        Verifier.Report report = Verifier.verify(b);
        assertFalse(report.ok(), "多出的文件应让核验不通过");
        assertTrue(report.results().stream().anyMatch(
                        r -> r.name().equals("extra.txt") && r.detail().contains("清单中无此文件")),
                () -> report.results().toString());
    }

    /** manifest.json 自身不算「多出的文件」。 */
    @Test
    void manifestItselfIsNotAnExtraFile(@TempDir Path dir) throws Exception {
        Path b = batch(dir, "0".repeat(64));
        String real = sha256(b.resolve("data.txt"));
        Files.writeString(b.resolve("manifest.json"), """
                {"runId":"r1","files":[{"name":"data.txt","bytes":6,"sha256":"%s"}]}
                """.formatted(real));

        Verifier.Report report = Verifier.verify(b);
        assertTrue(report.ok(), () -> report.results().toString());
    }

    /**
     * **子目录里塞进来的文件 → 也必须算核验失败。**
     *
     * <p>产出本来就可能落在子目录（每行一图、output path 自带子目录），
     * 清单里记的也是「相对批次目录」的路径。早先 {@code unlistedFiles} 只
     * {@code Files.list} 一层并过滤掉目录，于是顶层以下的文件**完全不可见**：
     * 实测往 {@code sub/} 放一份逐字节相同的 {@code data.txt}，
     * {@code verify} 报「核验通过」退出码 0。
     *
     * <p>注意用例故意用「逐字节相同」：换成不同内容反而会把话题扯向
     * 「内容不对」，而这里的病灶是**有第二个文件在场且没人提它**。
     */
    @Test
    void catchesFileHiddenInSubdirectory(@TempDir Path dir) throws Exception {
        Path b = batch(dir, "0".repeat(64));
        String real = sha256(b.resolve("data.txt"));
        Files.writeString(b.resolve("manifest.json"), """
                {"runId":"r1","files":[{"name":"data.txt","bytes":6,"sha256":"%s"}]}
                """.formatted(real));
        Path sub = Files.createDirectories(b.resolve("sub"));
        Files.write(sub.resolve("data.txt"), Files.readAllBytes(b.resolve("data.txt")));

        Verifier.Report report = Verifier.verify(b);
        assertFalse(report.ok(), "子目录里多出的文件应让核验不通过");
        assertTrue(report.results().stream().anyMatch(r -> r.name().equals("sub/data.txt")
                        && r.detail().contains("清单中无此文件")),
                () -> report.results().toString());
    }

    /**
     * 反向：**清单确实列了子目录里的产物时，核验必须通过。**
     *
     * <p>只有这一条在，上面那条才算「抓的是多出的文件」，而不是「见到子目录就报错」。
     * 少了它，递归改动会把合法的每行一图批次全判成不通过——那种红比漏报更糟。
     */
    @Test
    void passesWhenSubdirectoryArtifactIsListed(@TempDir Path dir) throws Exception {
        Path b = dir.resolve("batch");
        Files.createDirectories(b.resolve("qrcode"));
        byte[] bytes = "QR\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(b.resolve("qrcode", "row_1.png"), bytes);
        Files.writeString(b.resolve("manifest.json"), """
                {"runId":"r1","files":[{"name":"qrcode/row_1.png","bytes":%d,"sha256":"%s"}]}
                """.formatted(bytes.length, sha256(b.resolve("qrcode", "row_1.png"))));

        Verifier.Report report = Verifier.verify(b);
        assertTrue(report.ok(), () -> report.results().toString());
    }

    /**
     * **子目录里的同名 manifest.json 也要报**——豁免只给**根上那一份**。
     *
     * <p>早先的排除条件是「文件名等于 manifest.json」，于是往子目录塞一个同名文件
     * 就进了隐身位。批次里只该有一份清单（在根上），子目录出现同名文件就是多出的文件。
     */
    @Test
    void catchesManifestJsonHidingInSubdirectory(@TempDir Path dir) throws Exception {
        Path b = batch(dir, "0".repeat(64));
        String real = sha256(b.resolve("data.txt"));
        Files.writeString(b.resolve("manifest.json"), """
                {"runId":"r1","files":[{"name":"data.txt","bytes":6,"sha256":"%s"}]}
                """.formatted(real));
        Path sub = Files.createDirectories(b.resolve("备份"));
        Files.write(sub.resolve("manifest.json"), Files.readAllBytes(b.resolve("manifest.json")));

        Verifier.Report report = Verifier.verify(b);
        assertFalse(report.ok(), "子目录里的 manifest.json 应算多出的文件");
        assertTrue(report.results().stream().anyMatch(r -> r.name().equals("备份/manifest.json")),
                () -> report.results().toString());
    }

    /**
     * 伪造清单（把 sha256 改成 `000…0`，而文件是好的）也必须失败。
     *
     * <p>这是与 {@link #catchesModifiedFile} 相反方向的篡改：那回是「文件变了、
     * 清单没变」，这回是「文件没变、清单被伪造成一致」。
     * verify 的承诺是「产物与清单对得上」，所以两种情况都必须报不符——
     * 否则「核验通过」这句话不构成任何保证。
     */
    @Test
    void catchesForgedManifestChecksum(@TempDir Path dir) throws Exception {
        Path b = batch(dir, "0".repeat(64));
        Files.writeString(b.resolve("manifest.json"), """
                {"runId":"r1","files":[{"name":"data.txt","bytes":6,"sha256":"%s"}]}
                """.formatted("0".repeat(64)));

        Verifier.Report report = Verifier.verify(b);
        assertFalse(report.ok(), "清单里的假校验和应让核验不通过");
        assertTrue(report.results().stream().anyMatch(r -> r.detail().contains("校验和不符")),
                () -> report.results().toString());
    }

    /**
     * **截断**后的文件必须被抓到——清单里仍记着**原长度**的校验和。
     *
     * <p>实测（docs/13 §9）截断一半的产物会被抓；这里固化它。
     * 比「改一个字节」更接近真实故障（写盘中断、传输截断）。
     *
     * <p>注意别写成「先截断、再按截断后内容重算清单」——那是在伪造一致性，
     * verify 当然报通过，测试也就空转了（我第一版就这么写错、被测出来）。
     * 正确形态：清单保持原值，只改文件。
     *
     * <p>另：抓它的是**校验和**，不是清单里的 {@code bytes}——
     * {@code Verifier} 只比 sha256，从不比字节数（{@code bytes} 仅用于展示）。
     */
    @Test
    void catchesTruncatedArtifact(@TempDir Path dir) throws Exception {
        Path b = batch(dir, "0".repeat(64));
        String original = sha256(b.resolve("data.txt"));   // 先取**原始**校验和
        Files.write(b.resolve("data.txt"),
                "abc".getBytes(java.nio.charset.StandardCharsets.UTF_8));   // 再截断成 3 字节
        Files.writeString(b.resolve("manifest.json"), """
                {"runId":"r1","files":[{"name":"data.txt","bytes":6,"sha256":"%s"}]}
                """.formatted(original));                  // 清单仍记原值

        Verifier.Report report = Verifier.verify(b);
        assertFalse(report.ok(), "截断后的文件应让核验不通过");
        assertTrue(report.results().stream().anyMatch(r -> r.detail().contains("校验和不符")),
                "截断由校验和查出：" + report.results());
    }
}
