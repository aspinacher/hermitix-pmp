package com.bb_docs.hermitix.seed.plugin.builtin.post;

import com.bb_docs.hermitix.seed.spi.PostProcessor;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class ZipPostProcessor implements PostProcessor {

    private static final long FIXED_MILLIS = LocalDateTime.of(1980, 1, 1, 0, 0, 2)
            .toEpochSecond(ZoneOffset.UTC) * 1000;

    @Override
    public String type() {
        return "zip";
    }

    @Override
    public List<Path> process(Path batchDir, List<Path> artifacts, Map<String, Object> options) {
        if (artifacts.isEmpty()) {
            throw new IllegalArgumentException(
                    "zip 后处理没有可打包的产物（本输出端没有落盘文件，如 jdbc）");
        }
        Path zip = batchDir.resolve(zipName(artifacts, options));

        record Entry(String name, Path file) {
        }
        List<Entry> entries = new ArrayList<>();
        for (Path artifact : artifacts) {
            if (!Files.isRegularFile(artifact)) {
                throw new IllegalStateException("zip 的输入产物不存在：" + artifact);
            }
            entries.add(new Entry(batchDir.relativize(artifact).toString().replace('\\', '/'),
                    artifact));
        }
        entries.sort(Comparator.comparing(Entry::name));

        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            out.setLevel(Deflater.BEST_SPEED);
            for (Entry entry : entries) {
                ZipEntry ze = new ZipEntry(entry.name());
                ze.setTime(FIXED_MILLIS);
                out.putNextEntry(ze);
                out.write(Files.readAllBytes(entry.file()));
                out.closeEntry();
            }
        } catch (IOException e) {
            throw new UncheckedIOException("无法写打包文件：" + zip, e);
        }
        return List.of(zip);
    }

    private static String zipName(List<Path> artifacts, Map<String, Object> options) {
        Object name = options.get("name");
        if (name != null && !String.valueOf(name).isBlank()) {
            return sanitize(String.valueOf(name));
        }
        if (artifacts.size() == 1) {
            String base = artifacts.get(0).getFileName().toString();
            int dot = base.lastIndexOf('.');
            return (dot > 0 ? base.substring(0, dot) : base) + ".zip";
        }
        return "bundle.zip";
    }

    private static String sanitize(String name) {
        String cleaned = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        return cleaned.isBlank() ? "bundle.zip" : cleaned;
    }
}