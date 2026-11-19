package com.bb_docs.hermitix.seed.service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 文件校验和工具（见 docs/05 §6）。 */
public final class Checksums {

    private Checksums() {
    }

    /**
     * 文件 SHA-256：**流式**读，不整块进堆。
     *
     * <p>早先这里是 {@code digest(Files.readAllBytes(file))}——对 GB 级产物
     * 等于要求堆比文件还大。实测 64 MB 产物 + 32 MB 堆直接 OOM，
     * 而「算个校验和」本不该有这个前提。改成 8 KB 缓冲逐块喂 digest。
     */
    public static String sha256(Path file) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }
        byte[] buffer = new byte[8192];
        try (InputStream in = Files.newInputStream(file)) {
            int read;
            while ((read = in.read(buffer)) > 0) {
                digest.update(buffer, 0, read);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法读取文件：" + file, e);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    /** 对**内存中的字节**算 SHA-256：用于「产物已拉回但没落盘」的场景。 */
    public static String sha256(byte[] data) {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JVM 不支持 SHA-256", e);
        }
        return HexFormat.of().formatHex(digest.digest(data));
    }

    public static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return -1;
        }
    }
}
