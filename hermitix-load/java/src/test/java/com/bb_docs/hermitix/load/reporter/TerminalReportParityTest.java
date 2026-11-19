package com.bb_docs.hermitix.load.reporter;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 终端报表的格式断言。
 *
 * <p><b>这些期望值是 Go 版跑出来的实际输出</b>（internal/reporter 的
 * renderFinal），逐字抄的。阶段 3 的指标比对是两版报告直接 diff，
 * 差一个空格都会变成噪声——所以格式本身就是契约。
 */
class TerminalReportParityTest {

    /** 造一个确定的桶。 */
    private Bucket bucket() {
        Bucket b = new Bucket();
        b.iterations.set(1000);
        b.errors.get(ErrKind.OK).set(995);
        b.errors.get(ErrKind.TRANSPORT_ERROR).set(3);
        b.errors.get(ErrKind.CHECK_FAILED).set(2);
        b.composeMs.add(1.5);
        b.netMs.add(0.25);
        b.processMs.add(2.0);
        b.queueReqLen.set(0);
        b.setConnReuse(0.985);
        b.addTransaction("查询订单", 3.0, ErrKind.OK);
        b.addTransaction("查询订单", 5.0, ErrKind.OK);
        return b;
    }

    private TerminalReport.Snapshot snapshot() {
        return TerminalReport.snapshotOf(bucket(), Duration.ofSeconds(10), 0, 0);
    }

    /** 百分比：数值被精度吃掉时把分子分母一起显示。 */
    @Test
    void percentTextShowsFractionWhenTiny() {
        assertEquals("0.50%", TerminalReport.percentText(0.5, 5, 1000));
        // 极小值：百分比会被印成 0.00%，必须补上分子分母，
        // 否则"真的是 0"与"少得看不见"完全同形。
        assertEquals("0.00% (1/3000000)", TerminalReport.percentText(0.00003, 1, 3000000));
        assertEquals("0.00%", TerminalReport.percentText(0, 0, 100));
    }

    /** 毫秒按量级选精度：小于 10 用三位，否则两位，0 单独显示。 */
    @Test
    void msTextPicksPrecisionByMagnitude() {
        assertEquals("0", TerminalReport.msText(0));
        assertEquals("0.250", TerminalReport.msText(0.25));
        assertEquals("1.500", TerminalReport.msText(1.5));
        assertEquals("12.34", TerminalReport.msText(12.34));
        // 9.999 应走三位（小于 10）。
        assertEquals("9.999", TerminalReport.msText(9.999));
    }

    /** 终局报表的关键行要与 Go 版同形。 */
    @Test
    void finalReportHasExpectedShape() {
        String s = TerminalReport.renderFinal(snapshot(), List.of(
                new TerminalReport.SlaRow("查询订单P95", "p95",
                        "全局 < 800ms", "3ms", true, false)));

        assertTrue(s.contains("========== 压测结束 =========="), s);
        assertTrue(s.contains("总时长 10s   总迭代 1000   总错误率 0.50%"), s);
        assertTrue(s.contains("平均 TPS 100.0"), s);
        assertTrue(s.contains("引擎开销: 组装段 1.500ms / 处理段 2.000ms"), s);
        assertTrue(s.contains("事务汇总:"), s);
        assertTrue(s.contains("查询订单"), s);
        assertTrue(s.contains("SLA 判定:"), s);
        assertTrue(s.contains("达成"), s);
        // 错误分类明细：ok 不该出现（否则会显示成"总数/总数"）。
        assertTrue(s.contains("transport_error"), s);
        assertTrue(!s.contains("  ok  "), "ok 那一项不该出现在错误分类里：" + s);
    }

    /** 实时视图含关键行。 */
    @Test
    void liveReportHasExpectedShape() {
        String s = TerminalReport.renderLive(snapshot());
        assertTrue(s.contains("[场景运行中] 已运行 10s"), s);
        assertTrue(s.contains("迭代累计 1000"), s);
        assertTrue(s.contains("组装段 1.500ms"), s);
        // 队列与复用率那行只在实时视图里——Go 侧 renderFinal 没有它。
        assertTrue(s.contains("请求队列 0   连接复用率 98.5%"), s);
    }

    /** TDM 行只在真用了 TDM 时出现。 */
    @Test
    void tdmLineOnlyWhenUsed() {
        Bucket clean = bucket();
        TerminalReport.Snapshot snap = TerminalReport.snapshotOf(
                clean, Duration.ofSeconds(1), 0, 0);
        // 未用 TDM：不含该行。
        assertTrue(!TerminalReport.renderFinal(snap, List.of()).contains("TDM 取数"),
                "未用 TDM 时不该打印 TDM 行");

        Bucket used = bucket();
        used.tdm.fetchTotal = 42;
        used.tdm.errorTotal = 3;
        used.tdm.queueDepth = 7;
        used.tdm.fetchLatency.add(5);
        String s2 = TerminalReport.renderFinal(
                TerminalReport.snapshotOf(used, Duration.ofSeconds(1), 0, 0), List.of());
        assertTrue(s2.contains("TDM 取数 42 次（失败 3）  队列剩余 7"), s2);
    }

    /** 数据缺口要声明出来（docs/05：允许丢就必须让人知道丢了多少）。 */
    @Test
    void dataGapIsDeclared() {
        String s = TerminalReport.renderFinal(
                TerminalReport.snapshotOf(bucket(), Duration.ofSeconds(1), 7, 2), List.of());
        assertTrue(s.contains("sink 丢弃 7 条"), s);
        assertTrue(s.contains("环形缓冲回绕 2 次"), s);
    }
}
