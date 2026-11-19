package com.bb_docs.hermitix.seed.service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 运行清单（manifest.json）：记录本次运行的**复现三要素**（脚本 / 参数 / 种子）与产出
 * 文件的大小、校验和，供核验与复现（见 docs/05 §6）。
 */
public final class Manifest {

    private final List<Path> files = new ArrayList<>();

    /** 执行节点自报的 sha256（按路径）。控制节点读不到该文件时用它兜底。 */
    private final Map<String, String> reportedSha = new java.util.LinkedHashMap<>();

    /**
     * 产物补齐器：本地读不到时把远端产物拉回来（见 docs/30 §8）。
     * null 表示不做补齐——单机执行走这条，行为与改造前一致。
     */
    private java.util.function.Function<Path, byte[]> fetcher;

    /** 失败原因；{@code null} 表示这是完整批次（正式清单）。 */
    private String failure;

    public void add(Path file) {
        files.add(file);
    }

    /**
     * 移除**磁盘上已不存在**的产物条目。
     *
     * <p>后处理链可能删除原产物（aes-encrypt 删明文、用户开 zip cleanup）：
     * 条目是在删除之前记下的，不剔除的话 verify 会逐条报「文件缺失」，
     * 而 Manifest.write 阶段的 shaOf 更会直接抛（2026-11-13 post-processing
     * 示例实测：清单列 客户.csv，磁盘上只有 客户.csv.enc）。
     */
    public void retainExisting() {
        files.removeIf(f -> !Files.exists(f.toAbsolutePath().normalize()));
    }

    /** 设置产物补齐器；返回 this 以便链式调用。 */
    public Manifest fetcher(java.util.function.Function<Path, byte[]> fetcher) {
        this.fetcher = fetcher;
        return this;
    }

    /**
     * 标记这是一份**失败批次的残单**（见 docs/30 §10）。
     *
     * <p>失败不清洗半成品是既定选择，那就至少要让人知道「为什么停的」——
     * 否则使用者面对一个有文件却没有 {@code manifest.json} 的目录，
     * 既看不出进度，{@code verify} 也无从跑。
     *
     * <p>用 {@link #writePartial} 写出，文件名带 {@code .partial} 后缀，
     * 与正式清单区分开（后者代表「这一批是完整的」）。
     */
    public Manifest failedBecause(String reason) {
        this.failure = reason == null ? "" : reason;
        return this;
    }

    /** 是否已标记为失败残单。 */
    public boolean isPartial() {
        return failure != null;
    }

    /**
     * 登记一个**由远端执行节点写出**的产物及其自报 sha256。
     *
     * <p>控制节点与执行节点不共享文件系统时，本地读不到这个文件；此时
     * 「本地重算 sha256」会直接抛 {@link UncheckedIOException}（见 docs/30 §6
     * 的产物归属边界）。自报值让清单仍写得出来，且 {@code verify} 可与
     * 收方各自的记录对账。
     */
    public void addRemote(Path file, String sha256) {
        files.add(file);
        if (sha256 != null && !sha256.isBlank()) {
            reportedSha.put(file.toAbsolutePath().normalize().toString(), sha256);
        }
    }

    /**
     * 写出**失败残单**：文件名固定 {@code manifest.partial.json}（见 docs/30 §10）。
     *
     * <p>刻意不叫 {@code manifest.json}：那个名字代表「这一批完整」，
     * 而 {@code verify} 只认它。混用会让人把半成品当成完整批来核验。
     */
    public void writePartial(Path batchDir, String runId, String batch, LocalDateTime now,
                             Map<String, String> params, String script, long seed,
                             String failure) {
        failedBecause(failure);
        write(batchDir.resolve("manifest.partial.json"), runId, batch, now, params, script, seed);
    }

    public void write(Path json, String runId, String batch, LocalDateTime now,
                      Map<String, String> params, String script, long seed) {
        write(json, runId, batch, now, params, script, seed, 0, null);
    }

    /** 带**行号区间**的写出：replay 要复现同一切片，就得知道当时生成的是哪段。 */
    public void write(Path json, String runId, String batch, LocalDateTime now,
                      Map<String, String> params, String script, long seed,
                      long fromIndex, Long toIndex) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"runId\": \"").append(esc(runId)).append("\",\n");
        sb.append("  \"batch\": \"").append(esc(batch)).append("\",\n");
        sb.append("  \"generatedAt\": \"").append(esc(now.toString())).append("\",\n");
        sb.append("  \"script\": \"").append(esc(script == null ? "" : script)).append("\",\n");
        sb.append("  \"seed\": ").append(seed).append(",\n");
        // 行号区间（replay 用）：to 为 null 表示「到实体行数为止」
        sb.append("  \"fromIndex\": ").append(fromIndex).append(",\n");
        sb.append("  \"toIndex\": ").append(toIndex == null ? "null" : toIndex).append(",\n");
        sb.append("  \"params\": {");
        boolean firstParam = true;
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (!firstParam) {
                sb.append(", ");
            }
            firstParam = false;
            sb.append('"').append(esc(e.getKey())).append("\": \"").append(esc(e.getValue())).append('"');
        }
        sb.append("},\n");
        // 失败残单要能一眼看出「这批不完整、为什么停」（见 docs/30 §10）。
        // 完整批次也显式写 complete: true——读的人不必靠「没有这个字段」去推断。
        sb.append("  \"complete\": ").append(failure == null).append(",\n");
        if (failure != null) {
            sb.append("  \"failedBecause\": \"").append(esc(failure)).append("\",\n");
        }
        // 记「相对批次目录」的路径（产出可能落在子目录，如 qrcode/）
        Path base = json.toAbsolutePath().normalize().getParent();
        sb.append("  \"files\": [\n");
        for (int i = 0; i < files.size(); i++) {
            Path f = files.get(i);
            String name = base == null ? f.getFileName().toString()
                    : base.relativize(f.toAbsolutePath().normalize()).toString().replace('\\', '/');
            sb.append("    {\"name\": \"").append(esc(name)).append("\", ")
                    .append("\"bytes\": ").append(sizeOf(f)).append(", ")
                    .append("\"sha256\": \"").append(shaOf(f)).append("\"}")
                    .append(i < files.size() - 1 ? "," : "").append("\n");
        }
        sb.append("  ]\n}\n");
        try {
            Path parent = json.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(json, sb.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("无法写入运行清单：" + json, e);
        }
    }

    /**
     * 文件大小；本地读不到（执行节点在另一台机器）时报 -1。
     *
     * <p>{@link Checksums#size} 本就是读不到返回 -1，这里只是让它在这条路径上
     * 与 {@link #shaOf} 的兜底口径一致。
     */
    private long sizeOf(Path f) {
        if (Files.isRegularFile(f)) {
            return Checksums.size(f);
        }
        // 本地没有但拉得到：字节数也应是拉回内容的真实长度，
        // 否则清单里是 bytes:-1 配一个真实 sha256，自相矛盾
        if (fetcher != null) {
            byte[] bytes = fetcher.apply(f);
            if (bytes != null) {
                return bytes.length;
            }
            if (java.nio.file.Files.isRegularFile(f)) {
                return Checksums.size(f);
            }
        }
        return -1;
    }

    /**
     * 文件 sha256：本地能读就**自己算**（顺带校验执行节点自报值），
     * 读不到才退回自报值。两边都没有就明确报错——那说明控制/执行节点
     * 不共享文件系统、而执行节点又没回传哈希，属于配置问题。
     */
    private String shaOf(Path f) {
        if (Files.isRegularFile(f)) {
            return Checksums.sha256(f);
        }
        // 本地没有：先把远端产物拉回来。fetcher 若已把它落盘，
        // 下一轮就能走上面的 Files 分支（流式算哈希，不驻留堆）。
        if (fetcher != null) {
            byte[] bytes = fetcher.apply(f);
            if (bytes != null) {
                return Checksums.sha256(bytes);
            }
            if (java.nio.file.Files.isRegularFile(f)) {
                return Checksums.sha256(f);
            }
        }
        String reported = reportedSha.get(f.toAbsolutePath().normalize().toString());
        if (reported != null) {
            return reported;
        }
        throw new IllegalArgumentException("产物既不在本地、也拉取不到、执行节点也没回传校验和：" + f
                + "（控制/执行节点若不共享文件系统，须配置 fetcher 或由执行节点回传 sha256，"
                + "见 docs/30 §8）");
    }

    /**
     * JSON 字符串转义。
     *
     * <p>除 5 种常见字符外，其余 C0 控制字符（0x00~0x1F）必须转成 {@code \\uXXXX}：
     * 它们原样输出会让 manifest **不是合法 JSON**，{@code ManifestReader} 随之解析失败。
     * 与 {@code web/Json#escape} 是同一条规则——参数值、脚本路径都来自用户输入。
     */
    private static String esc(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> sb.append(c < 0x20 ? String.format("\\u%04x", (int) c) : c);
            }
        }
        return sb.toString();
    }
}
