package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * html sink 的结构与自包含性测试。
 *
 * <p>自包含是硬约束（不引 CDN/图表库/字体）：压测环境常在内网，引外链的
 * 报表在那里就是一张白纸，而"报表打不开"比"报表难看"严重得多。
 */
class HtmlSinkParityTest {

    private Bucket sample() {
        Bucket b = new Bucket();
        b.ts = 1;
        b.iterations.set(1000);
        b.netMs.add(120);
        b.netMs.add(260);
        b.addTransaction("查询订单", 120, ErrKind.OK);
        b.addTransaction("查询订单", 260, ErrKind.OK);
        b.addError(ErrKind.TRANSPORT_ERROR);
        return b;
    }

    /** 六个段必须在:KPI / 流水线 / 错误分类 / 事务 / SLA / 缺口(有数据时)。 */
    @Test
    void htmlHasAllSections() {
        String html = HtmlReport.render("s1", sample(), 100.0, 10.0, 2, 1,
                List.of(new HtmlReport.SlaRow("P95", "p95", "全局 < 800ms", "260ms", true, false)));
        for (String marker : new String[]{
                "<h1>压测报表</h1>", "id=\"kpis\"", "流水线三段耗时", "错误分类",
                "事务汇总", "SLA 判定", "数据缺口"}) {
            // kpis 是 class 不是 id,这里退一步用 class 标记
            if (marker.startsWith("id=")) {
                assertTrue(html.contains("class=\"kpis\""), html);
                continue;
            }
            assertTrue(html.contains(marker), "报表应有 " + marker + ":\n" + html);
        }
        assertTrue(html.contains("发送段（网络 I/O）"), "三段段名要在: msg: " + html);
        assertTrue(html.contains("查询订单"), "事务名要在");
        assertTrue(html.contains("1000"), "总迭代要在");
    }

    /**
     * 自包含:不引任何外部资源。
     *
     * <p>判据不是"看起来没有":外链的常见形态(src=/href=)一个都不许有。
     */
    @Test
    void htmlIsSelfContained() {
        String html = HtmlReport.render("s", sample(), 1, 1, 0, 0, List.of());
        for (String bad : new String[]{"src=\"http", "href=\"http", "cdn.", "<script"}) {
            assertFalse(html.contains(bad), "不该引外部资源: " + bad);
        }
        assertTrue(html.contains("<style>"), "样式必须内联");
        assertTrue(html.contains("lang=\"zh-CN\""), "中文报表");
    }

    /** 用户输入必须转义(XSS:报表是会被发给别人看的)。 */
    @Test
    void htmlEscapesUserInput() {
        Bucket b = sample();
        b.addTransaction("<script>alert(1)</script>", 1, ErrKind.OK);
        String html = HtmlReport.render("<b>场景</b>", b, 1, 1, 0, 0, List.of());
        assertFalse(html.contains("<script>alert"), "事务名必须转义:\n" + html);
        String lt = "&" + "lt;";
        assertTrue(html.contains(lt + "script" + ("&" + "gt;")), "msg: " + html);
    }

    /** SLA 三态分开:数据不足不能显示成未达成(那会触发不必要的复测)。 */
    @Test
    void slaThreeStates() {
        String html = HtmlReport.render("s", sample(), 1, 1, 0, 0, List.of(
                new HtmlReport.SlaRow("达成项", "p95", "全局 < 800ms", "100ms", true, false),
                new HtmlReport.SlaRow("未达成项", "p95", "全局 < 50ms", "100ms", false, false),
                new HtmlReport.SlaRow("数据不足项", "p99", "查询订单 < 50ms", "-", true, true)));
        assertTrue(html.contains(">达成<"), html);
        assertTrue(html.contains(">未达成<"), html);
        assertTrue(html.contains(">数据不足<"), html);
    }

    /** 深一点的验收:落盘文件名与内容真落地。 */
    @Test
    void htmlSinkWritesFile(@TempDir Path dir) throws Exception {
        HtmlSink s = new HtmlSink(dir.toString(), "r");
        s.write(sample()); // Write 不该落盘
        assertFalse(Files.exists(dir.resolve("r.html")), "Write 不该落盘");
        s.setReport("场景X", sample(), 50, 5, 0, 0,
                List.of(new HtmlReport.SlaRow("P95", "p95", "全局 < 800ms", "100ms", true, false)));
        s.close();
        Path p = dir.resolve("r.html");
        assertTrue(Files.exists(p), "Close 必须落");
        String txt = Files.readString(p);
        assertTrue(txt.contains("场景X"), txt);
        assertTrue(txt.contains("压测报表"), txt);
        assertTrue(txt.length() > 2000, "自包含样式+六段,实得 " + txt.length());
    }
}
