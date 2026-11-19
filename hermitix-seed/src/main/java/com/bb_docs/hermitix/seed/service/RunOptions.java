package com.bb_docs.hermitix.seed.service;

import java.nio.charset.Charset;
import java.time.LocalDateTime;
import java.util.Map;

/**
 * 一次运行的选项（见 docs/07 §1 应用服务层）。
 *
 * @param scriptPath 脚本路径（记入清单，供 {@code replay} 复现）；可为 {@code null}
 * @param shards     分片数；{@code null} 或 {@code <1} 时串行生成（见 docs/11 §9）。
 *                   分片只改**求值**的并行度，不改种子，结果与串行逐字节一致。
 * @param dictEncoding 字典文件的解码字符集；null 表示 UTF-8。字典是工作区资源，
 *                     与输出同属一套 {@link WorkspaceConfig#defaultEncoding()} 约定
 * @param fromIndex    起始行号（含，默认 0）：生成行号区间 [from, from+行数)。
 *                     行的值只由「行号+种子」派生，所以**同索引同值**——
 *                     从 50 生成 10 条，与先全量 100 条再取 50~59，逐字节一致
 *                     （{@code RangeReproducibilityTest} 钉住）。0 表示从头
 */
public record RunOptions(Map<String, String> params, long seed, java.nio.file.Path outputRoot,
                         String batchPattern, LocalDateTime now, String scriptPath,
                         Integer shards, Charset dictEncoding, long fromIndex, Long toIndex) {

    public RunOptions {
        params = params == null ? Map.of() : Map.copyOf(params);
        now = now == null ? LocalDateTime.now() : now;
        if (fromIndex < 0) {
            throw new IllegalArgumentException("fromIndex 不能为负，当前：" + fromIndex);
        }
    }

    /** 起始行号；旧构造（无该参数）等价于 [0, 实体行数)。 */
    public RunOptions(Map<String, String> params, long seed, java.nio.file.Path outputRoot,
                      String batchPattern, LocalDateTime now, String scriptPath,
                      Integer shards, Charset dictEncoding) {
        this(params, seed, outputRoot, batchPattern, now, scriptPath, shards, dictEncoding, 0, null);
    }

    /** 不含脚本路径与分片数的便捷构造。 */
    public RunOptions(Map<String, String> params, long seed, java.nio.file.Path outputRoot,
                      String batchPattern, LocalDateTime now) {
        this(params, seed, outputRoot, batchPattern, now, null, null, null);
    }

    /** 含脚本路径、不分片的便捷构造。 */
    public RunOptions(Map<String, String> params, long seed, java.nio.file.Path outputRoot,
                      String batchPattern, LocalDateTime now, String scriptPath) {
        this(params, seed, outputRoot, batchPattern, now, scriptPath, null, null);
    }

    /** 含脚本路径与分片数、不含字典编码的便捷构造（等价于 UTF-8 字典）。 */
    public RunOptions(Map<String, String> params, long seed, java.nio.file.Path outputRoot,
                      String batchPattern, LocalDateTime now, String scriptPath, Integer shards) {
        this(params, seed, outputRoot, batchPattern, now, scriptPath, shards, null);
    }

    /** 起始行号（含）。 */
    public long fromIndex() {
        return fromIndex;
    }

    /** 结束行号（不含）；null 表示「到实体行数为止」。 */
    public Long toIndex() {
        return toIndex;
    }

    /** 分片数；未配时返回 1（即串行）。 */
    public int shardCount() {
        return shards == null || shards < 1 ? 1 : shards;
    }

    /** 字典解码字符集；未配时按 UTF-8（与改造前行为一致）。 */
    public Charset dictCharset() {
        return dictEncoding == null ? java.nio.charset.StandardCharsets.UTF_8 : dictEncoding;
    }

    public static RunOptions of(java.nio.file.Path outputRoot) {
        return new RunOptions(Map.of(), 1L, outputRoot, null, LocalDateTime.now(), null, null, null, 0, null);
    }
}
