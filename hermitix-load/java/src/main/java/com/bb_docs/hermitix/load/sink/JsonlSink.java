package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * jsonl sink：每个增量桶追加成一行 JSON（JSON Lines）。
 *
 * <p>分工（对齐 docs/05）：jsonl 逐秒追加供事后复盘追溯；
 * json 只在 Close 写终局快照供比对；html 给人看。
 *
 * <p><b>可靠级</b>：本地文件是事后复盘的唯一凭据，丢一份就少一份——
 * 装配时用 {@link Buffered.Level#RELIABLE}，队列满时阻塞生产者。
 *
 * <p>延迟到首次 Write 才建文件：没有任何数据时不落地一个空文件，
 * 否则结果目录里躺一堆 0 字节 jsonl，用户会以为压测跑过。
 */
public final class JsonlSink implements Sink {

    private static final DateTimeFormatter NAME_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Path path;
    private BufferedWriter w;
    private boolean opened;

    public JsonlSink(String dir, String name) {
        if (dir == null || dir.isEmpty()) {
            dir = ".";
        }
        if (name == null || name.isEmpty()) {
            // 时间戳保证多次运行不互相覆盖：复盘时每次压测都该有独立记录。
            name = "series-" + LocalDateTime.now().format(NAME_TS);
        }
        this.path = Paths.get(dir, name + ".jsonl");
    }

    @Override
    public String name() {
        return "jsonl";
    }

    @Override
    public synchronized void write(Bucket b) {
        try {
            if (!opened) {
                Files.createDirectories(path.getParent() == null
                        ? Paths.get(".") : path.getParent());
                w = Files.newBufferedWriter(path, StandardCharsets.UTF_8);
                opened = true;
            }
            w.write(BucketJson.bucket(b));
            w.write("\n");
            w.flush(); // 逐秒落盘:复盘要能在跑的过程中就读到
        } catch (IOException e) {
            throw new RuntimeException("jsonl 写入失败: " + path, e);
        }
    }

    @Override
    public synchronized void close() {
        if (w != null) {
            try {
                w.close();
            } catch (IOException ignored) {
            }
        }
    }

    /** 落盘路径（测试与诊断用）。 */
    public Path path() {
        return path;
    }
}