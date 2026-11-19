package com.bb_docs.hermitix.mock.server.proxy;

import com.bb_docs.hermitix.mock.server.base.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 请求/响应记录器：**行式 JSON**，一个交易组一个目录，按日期分文件。
 *
 * <p>为什么行式 JSON 而不是 CSV：头是复数、体可能是二进制（Base64），
 * CSV 的扁平二维结构表达不了；行式 JSON 还能被 {@code jq} 直接消费。
 *
 * <p>容量护栏：对齐 logback {@code totalSizeCap} 思路——
 * 单日文件超过 {@code maxFileBytes} 就停止写入（而非无限增长写满磁盘），
 * 并告警；历史文件保留 {@code maxHistoryDays} 天，超限删最旧。
 */
public final class RequestRecorder {

    private static final Logger log = LoggerFactory.getLogger(RequestRecorder.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final String FILE_PREFIX = "records-";

    /** 单文件硬上限（8MB）：超过即停写该文件，避免写满磁盘。 */
    public static final long DEFAULT_MAX_FILE_BYTES = 8L * 1024 * 1024;
    public static final int DEFAULT_MAX_HISTORY_DAYS = 14;
    /** 清理节流：保留期按**天**计，无须每记录都扫目录——两次清理至少间隔这么久。 */
    private static final long PRUNE_INTERVAL_MS = 10 * 60 * 1000L;

    private final Path dir;
    private final long maxFileBytes;
    private final int maxHistoryDays;
    /** 同组并发写保护（Netty 业务线程池多线程并发回写）。 */
    private final ReentrantLock lock = new ReentrantLock();
    /** 上次清理时刻（节流用；0 = 尚未清理 ⇒ 首条记录即清）。 */
    private volatile long lastPruneMs = 0L;

    public RequestRecorder(Path dir) {
        this(dir, DEFAULT_MAX_FILE_BYTES, DEFAULT_MAX_HISTORY_DAYS);
    }

    public RequestRecorder(Path dir, long maxFileBytes, int maxHistoryDays) {
        this.dir = dir;
        this.maxFileBytes = maxFileBytes > 0 ? maxFileBytes : DEFAULT_MAX_FILE_BYTES;
        this.maxHistoryDays = maxHistoryDays >= 0 ? maxHistoryDays : DEFAULT_MAX_HISTORY_DAYS;
    }

    /** 记录一条。任何 IO 失败都不抛——记录是附属功能，不能搞垮转发主链路。 */
    public void record(Entry e) {
        if (e == null) {
            return;
        }
        lock.lock();
        try {
            Path file = fileForToday();
            if (Files.exists(file) && safeSize(file) > maxFileBytes) {
                log.warn("记录文件已达上限（{} > {} 字节），停止写入: {}", safeSize(file), maxFileBytes, file);
                return;
            }
            Files.createDirectories(dir);
            String json = Json.MAPPER.writeValueAsString(e.toNode());
            Files.writeString(file, json + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException | RuntimeException ex) {
            log.warn("写记录失败（不影响转发）: {}", ex.toString());
        } finally {
            lock.unlock();
        }
        maybePrune();
    }

    /** 节流后的清理：首条记录即清（{@code lastPruneMs=0}），其后两次至少隔 {@link #PRUNE_INTERVAL_MS}。
     *  保留期按天计，**无须每记录都扫目录**——那是纯浪费（此前每条记录一次 {@code Files.list}）。 */
    private void maybePrune() {
        long now = System.currentTimeMillis();
        if (now - lastPruneMs < PRUNE_INTERVAL_MS) {
            return;
        }
        lastPruneMs = now;
        pruneOld();
    }

    private void pruneOld() {
        try (var files = Files.list(dir)) {
            LocalDate cutoff = LocalDate.now().minusDays(maxHistoryDays);
            for (Path p : files.filter(Files::isRegularFile).toList()) {
                LocalDate d = dateOf(p);
                if (d != null && d.isBefore(cutoff)) {
                    Files.deleteIfExists(p);
                }
            }
        } catch (IOException ignored) {
            // 清理失败仅少清一天，无需上抛
        }
    }

    /** 记录文件名形如 {@code records-yyyy-MM-dd.jsonl}；取不出日期返回 null。 */
    private static LocalDate dateOf(Path p) {
        String n = p.getFileName().toString();
        int dot = n.lastIndexOf('.');
        String stem = dot > 0 ? n.substring(0, dot) : n;
        if (!stem.startsWith(FILE_PREFIX)) {
            return null;
        }
        try {
            return LocalDate.parse(stem.substring(FILE_PREFIX.length()), DAY);
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    private Path fileForToday() {
        return dir.resolve(FILE_PREFIX + DAY.format(LocalDate.now()) + ".jsonl");
    }

    private static long safeSize(Path p) {
        try {
            return Files.size(p);
        } catch (IOException e) {
            return 0;
        }
    }

    /**
     * 一条记录（字段名即 JSON 键；body 一律 Base64，避免二进制/编码猜测）。
     *
     * <p><b>读记录的三个坑</b>：
     * <ul>
     *   <li>{@code upstreamStatus = 0} 表示**没有转发**（短路自答 / 纯观测），
     *       不是「上游返回了 0」——HTTP 没有 0 状态码，看到 0 就是没发出去；</li>
     *   <li>{@code ok} 判的是**转发**成败：未转发时为 true（没转就没失败，
     *       哪怕客户端拿到的是 403 短路拒绝）；</li>
     *   <li>{@code clientStatus} 才是客户端真正拿到的状态码 —— 与 {@code upstreamStatus}
     *        分开就是因为短路/观测脚本改写后两者会不同。</li>
     * </ul>
     */
    public record Entry(String ts, String group, String tx, String clientIp,
                        String method, String uri,
                        Map<String, List<String>> requestHeaders, byte[] requestBody,
                        int upstreamStatus, Map<String, List<String>> responseHeaders, byte[] responseBody,
                        int clientStatus,
                        long durationMs, boolean ok, String note) {

        public static Builder builder() {
            return new Builder();
        }

        Map<String, Object> toNode() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("ts", ts);
            m.put("group", group);
            m.put("tx", tx);
            m.put("clientIp", clientIp);
            m.put("method", method);
            m.put("uri", uri);
            m.put("reqHeaders", orEmpty(requestHeaders));
            m.put("reqBodyB64", b64(requestBody));
            m.put("upstreamStatus", upstreamStatus);
            m.put("respHeaders", orEmpty(responseHeaders));
            m.put("respBodyB64", b64(responseBody));
            m.put("clientStatus", clientStatus);
            m.put("durationMs", durationMs);
            m.put("ok", ok);
            m.put("note", note == null ? "" : note);
            return m;
        }

        private static Map<String, List<String>> orEmpty(Map<String, List<String>> m) {
            return m != null ? m : Map.of();
        }

        private static String b64(byte[] b) {
            return b != null && b.length > 0 ? Base64.getEncoder().encodeToString(b) : "";
        }

        /** 构造器（避免 14 参数的直接 new）。 */
        public static final class Builder {
            private String ts;
            private String group;
            private String tx;
            private String clientIp;
            private String method;
            private String uri;
            private Map<String, List<String>> reqHeaders;
            private byte[] reqBody;
            private int upstreamStatus;
            private Map<String, List<String>> respHeaders;
            private byte[] respBody;
            private int clientStatus;
            private long durationMs;
            private boolean ok;
            private String note;

            public Builder ts(String v) { this.ts = v; return this; }
            public Builder group(String v) { this.group = v; return this; }
            public Builder tx(String v) { this.tx = v; return this; }
            public Builder clientIp(String v) { this.clientIp = v; return this; }
            public Builder method(String v) { this.method = v; return this; }
            public Builder uri(String v) { this.uri = v; return this; }
            public Builder reqHeaders(Map<String, List<String>> v) { this.reqHeaders = v; return this; }
            public Builder reqBody(byte[] v) { this.reqBody = v; return this; }
            public Builder upstreamStatus(int v) { this.upstreamStatus = v; return this; }
            public Builder respHeaders(Map<String, List<String>> v) { this.respHeaders = v; return this; }
            public Builder respBody(byte[] v) { this.respBody = v; return this; }
            public Builder clientStatus(int v) { this.clientStatus = v; return this; }
            public Builder durationMs(long v) { this.durationMs = v; return this; }
            public Builder ok(boolean v) { this.ok = v; return this; }
            public Builder note(String v) { this.note = v; return this; }

            public Entry build() {
                return new Entry(ts, group, tx, clientIp, method, uri, reqHeaders, reqBody,
                    upstreamStatus, respHeaders, respBody, clientStatus, durationMs, ok, note);
            }
        }
    }
}
