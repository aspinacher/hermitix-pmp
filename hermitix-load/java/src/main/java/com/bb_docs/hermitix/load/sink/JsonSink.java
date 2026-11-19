package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.json.Json;
import com.bb_docs.hermitix.load.metrics.Bucket;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * json sink：只在 Close 时写一份终局汇总。
 *
 * <p>与 jsonl 的分工（docs/05）：json 是"跑完之后"的完整状态，
 * 比对工具（tools/lib/compare）要的就是这个形状。逐秒 Write 却只在
 * Close 落盘是有意的——逐秒覆写会让读取方不确定读到哪一刻。
 *
 * <p>Write 是空实现（不抛、不落盘）。Summary 由引擎在 Close 前注入
 * （{@link #setSummary}），未注入则写空快照，让文件一定存在——
 * 读取方"读到空"比"文件不存在"更容易排查。
 */
public final class JsonSink implements Sink {

    private static final DateTimeFormatter NAME_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** 终局汇总。字段与 Go 版 {@code internal/sink.Summary} 的 json tag 对应。 */
    public static final class Summary {
        public String scenario;
        public Bucket total;
        public double tps;
        public double elapsedSec;
        public int dropped;
        public int ringWrapped;
        public String slaJson; // 已序列化的 SLA 片段；null 时省略
        /** 文件型产物路径(json/html);桌面结果页的"产物/打开目录"数据源。 */
        public java.util.List<String> artifacts = java.util.List.of();

        public String toJson() {
            // 字段与 Go 版 internal/sink.Summary 的 json tag 逐字一致;
            // 组装走 LinkedHashMap + Json.write(Jackson 内核,P2 统一)。
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("scenario", scenario == null ? "" : scenario);
            m.put("total", BucketJson.toMap(total == null ? new Bucket() : total));
            m.put("tps", tps);
            m.put("elapsedSec", elapsedSec);
            m.put("artifacts", artifacts);
            if (dropped != 0) {
                m.put("dropped", dropped);
            }
            if (ringWrapped != 0) {
                m.put("ringWrapped", ringWrapped);
            }
            if (slaJson != null && !slaJson.isEmpty()) {
                m.put("sla", Json.parse(slaJson));
            }
            return Json.write(m);
        }
    }

    private final Path path;

    /** 产物文件路径(终局报告落点;结果页的"打开所在目录"用)。 */
    public Path path() {
        return path;
    }
    private Summary summary;
    private boolean written;

    public JsonSink(String dir, String name) {
        if (dir == null || dir.isEmpty()) {
            dir = ".";
        }
        if (name == null || name.isEmpty()) {
            name = "result-" + LocalDateTime.now().format(NAME_TS);
        }
        this.path = Paths.get(dir, name + ".json");
    }

    @Override
    public String name() {
        return "json";
    }

    @Override
    public void write(Bucket b) {
        // 终局快照只在 Close 时写一次。
    }

    public synchronized void setSummary(Summary s) {
        this.summary = s;
    }

    @Override
    public synchronized void close() {
        if (written) {
            return;
        }
        written = true;
        Summary s = summary == null ? new Summary() : summary;
        try {
            Files.createDirectories(path.getParent() == null
                    ? Paths.get(".") : path.getParent());
            Files.writeString(path, s.toJson(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("json 终局写入失败: " + path, e);
        }
    }

}