package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.NamingTemplate;
import com.bb_docs.hermitix.seed.kernel.NamingVars;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** 批次：一次运行落到独立目录，互不覆盖（见 docs/05 §4）。 */
public final class Batch {

    public static final String DEFAULT_DIR_PATTERN = "{date:yyyyMMdd}_{time:HHmmss}_{batch}";

    private final Path dir;
    private final String runId;
    private final String name;

    private Batch(Path dir, String runId, String name) {
        this.dir = dir;
        this.runId = runId;
        this.name = name;
    }

    public static Batch create(Path outputRoot, String dirPattern, LocalDateTime now,
                              String scriptName, Map<String, String> params) {
        String runId = now.format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                + "-" + Integer.toHexString(ThreadLocalRandom.current().nextInt(0x1000, 0x10000));
        String name = "B" + now.format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        String pattern = dirPattern == null ? DEFAULT_DIR_PATTERN : dirPattern;
        String dirName = NamingTemplate.render(pattern,
                new NamingVars(scriptName, "", runId, name, now, 0, params));
        Path dir = outputRoot.resolve(dirName);
        try {
            Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("无法创建批次目录：" + dir, e);
        }
        return new Batch(dir, runId, name);
    }

    public Path dir() {
        return dir;
    }

    public String runId() {
        return runId;
    }

    public String name() {
        return name;
    }
}
