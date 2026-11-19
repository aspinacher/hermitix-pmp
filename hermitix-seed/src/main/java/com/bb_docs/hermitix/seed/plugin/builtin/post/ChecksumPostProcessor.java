package com.bb_docs.hermitix.seed.plugin.builtin.post;

import com.bb_docs.hermitix.seed.spi.PostProcessor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 校验文件后处理（docs/31 #10）：为每个产物写一份
 * {@code <文件>.<算法小写>} 校验文件（如 {@code 订单.csv.sha256}），
 * 内容为标准格式：{@code <十六进制小写>  <相对批次目录的文件名>}（两空格，
 * 与 sha256sum 校验工具兼容，下游可直接 {@code sha256sum -c}）。
 *
 * <p>参数：{@code algorithm}（默认 {@code SHA-256}，可 MD5/SHA-1/SHA-512 等 JDK 支持的算法）。
 * 内容只依赖产物字节，天然逐字节可复现。
 */
public final class ChecksumPostProcessor implements PostProcessor {

    @Override
    public String type() {
        return "checksum";
    }

    @Override
    public List<Path> process(Path batchDir, List<Path> artifacts, Map<String, Object> options) {
        String algorithm = options.get("algorithm") == null
                ? "SHA-256" : String.valueOf(options.get("algorithm"));
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance(algorithm);
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "未知的校验算法：" + algorithm + "（JDK MessageDigest 不支持：" + e.getMessage() + "）");
        }

        List<Path> created = new ArrayList<>();
        for (Path artifact : artifacts) {
            if (!Files.isRegularFile(artifact)) {
                throw new IllegalStateException(
                        "checksum 的输入产物不存在：" + artifact + "（只处理已落盘文件）");
            }
            byte[] hash = digest.digest(Files2.read(artifact));
            String hex = Hex2.lower(hash);
            String sidecarName = artifact.getFileName().toString()
                    + "." + algorithm.toLowerCase().replace("-", "");
            Path sidecar = artifact.resolveSibling(sidecarName);
            String relative = batchDir.relativize(artifact).toString().replace('\\', '/');
            Files2.write(sidecar, hex + "  " + relative + "\n", StandardCharsets.UTF_8);
            created.add(sidecar);
        }
        return created;
    }

    /** 小工具集中一处，避免散落的 try/catch 噪音（仅本包用）。 */
    static final class Files2 {
        private Files2() {
        }

        static byte[] read(Path file) {
            try {
                return Files.readAllBytes(file);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException("无法读取待校验产物：" + file, e);
            }
        }

        static void write(Path file, String content, java.nio.charset.Charset cs) {
            try {
                Files.writeString(file, content, cs);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException("无法写校验文件：" + file, e);
            }
        }
    }

    /** 十六进制小写（按码位拼，不依赖 String.format 的区域行为）。 */
    static final class Hex2 {
        private static final char[] DIGITS = "0123456789abcdef".toCharArray();

        private Hex2() {
        }

        static String lower(byte[] bytes) {
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                int v = b & 0xFF;
                sb.append(DIGITS[v >>> 4]).append(DIGITS[v & 0x0F]);
            }
            return sb.toString();
        }
    }
}
