package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.TestTemp;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 插件包签名工具与校验器：同一套算法（Ed25519 分离式签名）两边对得上——
 * 发布侧 {@link PluginPackageSigner} 签名，装载侧 {@link PluginSignatureVerifier} 验签。
 * 低层方法**进程内**直接调（子进程跑的代码不进 JaCoCo，只有退出码那几条分支才值得开子进程）。
 *
 * @author aspinacher
 * @since 2026-10-15
 */
class PluginPackageSignerTests {

    /** 跑一次 {@code main --gen-key} 并抓取打印的两行（公钥 / 私钥）。 */
    private static String[] genKeys() throws Exception {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            PluginPackageSigner.main(new String[]{"--gen-key"});
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8).trim().split("\\R");
    }

    @Test
    void signVerifyRoundTripAndErrors() throws Exception {
        Path dir = TestTemp.dir("signer");
        String[] keys = genKeys();
        assertEquals(2, keys.length, "应打印公钥与私钥两行");

        // 进程内 main --sign → 生成 <包>.sig
        Path pack = dir.resolve("p.zip");
        byte[] content = "plugin-payload".getBytes(StandardCharsets.UTF_8);
        Files.write(pack, content);
        PluginPackageSigner.main(new String[]{"--sign", pack.toString(), "--key", keys[1]});
        Path sig = dir.resolve("p.zip.sig");
        assertTrue(Files.exists(sig), "应生成签名文件");

        // 发布侧 sign 与装载侧验签同算法：公钥可验通过
        PluginSignatureVerifier verifier = new PluginSignatureVerifier(keys[0]);
        String signature = PluginPackageSigner.sign(content, keys[1]);
        verifier.verify(content, signature);       // 不抛即通过
        verifier.verifyPackage(pack.toFile());     // 用同名 .sig 校验磁盘包

        // 验签失败分支：空签名 / 内容被改 / 缺签名文件 / 公钥非法
        assertThrows(RuntimeException.class, () -> verifier.verify(content, ""));
        assertThrows(RuntimeException.class, () -> verifier.verify("tampered".getBytes(StandardCharsets.UTF_8), signature));
        Path unsigned = dir.resolve("u.zip");
        Files.write(unsigned, content);
        assertThrows(IllegalStateException.class, () -> verifier.verifyPackage(unsigned.toFile()));
        assertThrows(IllegalArgumentException.class, () -> new PluginSignatureVerifier(null));
        assertThrows(IllegalArgumentException.class, () -> new PluginSignatureVerifier(""));
        assertThrows(IllegalArgumentException.class, () -> new PluginSignatureVerifier("!!not-base64!!"));

        // 用另一对密钥签的包 → 验签不通过（不同公钥）
        String[] other = genKeys();
        Path otherPack = dir.resolve("o.zip");
        Files.write(otherPack, content);
        Files.writeString(dir.resolve("o.zip.sig"), PluginPackageSigner.sign(content, other[1]));
        assertThrows(IllegalStateException.class, () -> verifier.verifyPackage(otherPack.toFile()));

        assertFalse(PluginPackageSigner.sign(content, keys[1]).isBlank());
        assertTrue(Files.deleteIfExists(pack) && Files.deleteIfExists(sig));
    }

    @Test
    void cliExitCodes() throws Exception {
        // 退出码/用法这几条分支会 System.exit，开子进程跑（进程内跑会拖垮测试 JVM）
        Path dir = TestTemp.dir("signer-cli");
        String[] keys = genKeys();
        Path pack = dir.resolve("p.zip");
        Files.write(pack, "x".getBytes(StandardCharsets.UTF_8));

        Cli missing = cli(dir, "--sign", dir.resolve("none.zip").toString(), "--key", keys[1]);
        assertEquals(1, missing.code());
        assertTrue(missing.err().contains("none.zip"));

        Cli noArgs = cli(dir);
        assertEquals(1, noArgs.code());
        assertTrue(noArgs.err().contains("--gen-key"));   // 用法行里的 ASCII 片段
    }

    private record Cli(int code, String err) {
    }

    private static Cli cli(Path dir, String... args) throws Exception {
        boolean win = System.getProperty("os.name").toLowerCase().contains("win");
        List<String> cmd = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", win ? "java.exe" : "java").toString(),
                "-cp", System.getProperty("java.class.path"), PluginPackageSigner.class.getName()));
        cmd.addAll(List.of(args));
        Process process = new ProcessBuilder(cmd).directory(dir.toFile()).start();
        process.getInputStream().readAllBytes();     // 排空 stdout，防子进程写阻塞
        String err = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
        process.waitFor();
        return new Cli(process.exitValue(), err);
    }
}
