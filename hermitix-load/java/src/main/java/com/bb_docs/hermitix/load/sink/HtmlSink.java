package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.sla.Evaluator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * html sink：把终局汇总写成一份自包含静态 HTML 报表。
 *
 * <p>与 JsonSink 的分工：json 给机器读（比对、CI），html 给人读
 * （贴邮件、挂 CI 产物、丢给不看终端的人）。两者消费同一份数据，
 * 数字必然一致。
 *
 * <p>之所以终局才写而不是逐秒覆写：与 JsonSink 同一理由——读取方需要
 * "跑完之后"的完整状态，逐秒文件会让人不确定读到哪一刻。
 */
public final class HtmlSink implements Sink {

    private static final DateTimeFormatter NAME_TS =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final Path path;

    /** 产物文件路径(终局报告落点;结果页的"打开所在目录"用)。 */
    public Path path() {
        return path;
    }
    private String scenario;
    private Bucket total;
    private double tps;
    private double elapsedSec;
    private int dropped;
    private int ringWrapped;
    private List<HtmlReport.SlaRow> slaRows = List.of();
    private boolean written;

    public HtmlSink(String dir, String name) {
        if (dir == null || dir.isEmpty()) {
            dir = ".";
        }
        if (name == null || name.isEmpty()) {
            name = "report-" + LocalDateTime.now().format(NAME_TS);
        }
        this.path = Paths.get(dir, name + ".html");
    }

    @Override
    public String name() {
        return "html";
    }

    @Override
    public void write(Bucket b) {
        // 终局报表只在 Close 时写一次(与 JsonSink 同理)。
    }

    /** 由引擎在 Close 前注入终局数据。 */
    public synchronized void setReport(String scenario, Bucket total, double tps,
                                       double elapsedSec, int dropped, int ringWrapped,
                                       List<HtmlReport.SlaRow> slaRows) {
        this.scenario = scenario;
        this.total = total;
        this.tps = tps;
        this.elapsedSec = elapsedSec;
        this.dropped = dropped;
        this.ringWrapped = ringWrapped;
        this.slaRows = slaRows == null ? List.of() : slaRows;
    }

    @Override
    public synchronized void close() {
        if (written) {
            return;
        }
        written = true;
        String html = HtmlReport.render(scenario, total, tps, elapsedSec,
                dropped, ringWrapped, slaRows);
        try {
            Files.createDirectories(path.getParent() == null
                    ? Paths.get(".") : path.getParent());
            Files.writeString(path, html, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("html 终局写入失败: " + path, e);
        }
    }


    /** 把 SLA 判定结果转成渲染行（sink 侧独立形状，不依赖 reporter）。 */
    public static List<HtmlReport.SlaRow> slaRowsOf(List<Evaluator.Result> results) {
        List<HtmlReport.SlaRow> out = new java.util.ArrayList<>();
        for (Evaluator.Result r : results) {
            out.add(new HtmlReport.SlaRow(r.name, r.metric, r.expected, r.actual,
                    r.passed, r.insufficient));
        }
        return out;
    }
}