package com.bb_docs.hermitix.load.sla;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;
import com.bb_docs.hermitix.load.scenario.Sla;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SLA 判定的口径一致性测试。
 *
 * <p>期望值来自 Go 侧 {@code internal/sla} 的语义与 docs/06 M6：
 * 判定是纯计算，"数据不足 ≠ 未达成"的区分必须一致——
 * 混在一起会让"没跑够"和"没达标"看起来一样，低 TPS 场景下
 * SLA 永远红，用户第一反应是引擎算错了。
 */
class SlaParityTest {

    /** 无规则：空结果，不是 null、不是异常。 */
    @Test
    void noRulesNoResults() {
        Evaluator e = new Evaluator(List.of(), 10.0);
        assertTrue(e.evaluate(new Bucket()).isEmpty());
        assertTrue(Evaluator.allPassed(e.evaluate(new Bucket())));
    }

    /** lt 方向:达到阈值 → 达成。 */
    @Test
    void ltPassesWhenUnder() {
        Bucket total = withNetSamples();
        Sla r = rule("P95", "p95", "lt");
        r.thresholdMs = 800;
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 10).evaluate(total);
        assertEquals(1, rs.size());
        assertTrue(rs.get(0).passed, "800ms 阈值下 P95 应达成");
        assertFalse(rs.get(0).insufficient);
        assertEquals("全局 < 800ms", rs.get(0).expected, "期望描述 = scope+op+值");
    }

    /** lt 方向:超出阈值 → 未达成（且不是"数据不足"）。 */
    @Test
    void ltFailsWhenOver() {
        Bucket total = withNetSamples();
        Sla r = rule("P95", "p95", "lt");
        r.thresholdMs = 1; // 门槛设到样本值以下
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 10).evaluate(total);
        assertFalse(rs.get(0).passed);
        assertFalse(rs.get(0).insufficient, "样本够多:这是未达成,不是数据不足");
    }

    /** gt 方向(TPS 下限):高于阈值 → 达成。 */
    @Test
    void gtPassesWhenOver() {
        Bucket total = new Bucket();
        total.iterations.set(500);
        Sla r = rule("TPS下限", "tps", "gt");
        r.threshold = 40;
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 10).evaluate(total);
        assertTrue(rs.get(0).passed, "500 迭代 / 10s = 50 TPS > 40");
        assertEquals("全局 > 40.0 TPS", rs.get(0).expected);
        assertEquals("50.0 TPS", rs.get(0).actual, "TPS 保留一位");
    }

    /** errorRate:比率用百分数显示（更符合直觉）。 */
    @Test
    void errorRateAsPercent() {
        Bucket total = new Bucket();
        total.iterations.set(100);
        total.addError(ErrKind.TRANSPORT_ERROR);
        Sla r = rule("错误率", "errorRate", "lt");
        r.thresholdPercent = 0.05;
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 10).evaluate(total);
        assertEquals("1.00%", rs.get(0).actual);
        assertTrue(rs.get(0).passed, "1% < 5%");
    }

    /** 分位数样本不足 10 个:数据不足（不算失败）。 */
    @Test
    void percentileWithFewSamplesIsInsufficient() {
        Bucket total = new Bucket();
        for (int i = 0; i < 3; i++) {
            total.netMs.add(5);
        }
        Sla r = rule("P99", "p99", "lt");
        r.thresholdMs = 800;
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 10).evaluate(total);
        Evaluator.Result res = rs.get(0);
        assertTrue(res.insufficient, "3 个样本判 P99 没有统计意义");
        assertTrue(res.passed, "insufficient 时 passed 也置真——调用方只看 passed 不该误判");
        assertFalse(res.reason.isEmpty(), "必须说明为什么数据不足");
        assertTrue(res.reason.contains("3"), res.reason);
    }

    /** 事务未采集到:数据不足 + 事务名进 Reason。 */
    @Test
    void missingTransactionIsInsufficient() {
        Sla r = rule("不存在的事务", "p95", "lt");
        r.transaction = "支付";
        r.thresholdMs = 800;
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 10).evaluate(new Bucket());
        assertTrue(rs.get(0).insufficient);
        assertEquals("-", rs.get(0).actual);
        assertTrue(rs.get(0).reason.contains("支付"), rs.get(0).reason);
    }

    /** 事务级指标从事务统计取（不是全局桶）。 */
    @Test
    void transactionScopedUsesTxStat() {
        Bucket total = new Bucket();
        for (int i = 0; i < 20; i++) {
            total.addTransaction("查询", 10, ErrKind.OK); // 事务 P95=10
            total.netMs.add(200);                          // 全局慢得多
        }
        Sla r = rule("事务P95", "p95", "lt");
        r.transaction = "查询";
        r.thresholdMs = 50;
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 10).evaluate(total);
        assertTrue(rs.get(0).passed, "事务自己的 P95=10ms,该过 50ms 的线");
        assertEquals("查询 < 50ms", rs.get(0).expected, "scope 是事务名");
    }

    /** 全部判完再返回:某条规则引用不存在的事务,不该让其他断言失效。 */
    @Test
    void oneBadRuleDoesNotVoidOthers() {
        Bucket total = withNetSamples();
        Sla bad = rule("坏规则", "p95", "lt");
        bad.transaction = "不存在";
        bad.thresholdMs = 800;
        Sla good = rule("好规则", "p95", "lt");
        good.thresholdMs = 800;
        List<Evaluator.Result> rs = new Evaluator(List.of(bad, good), 10).evaluate(total);
        assertEquals(2, rs.size(), "两条都该有结果");
        assertTrue(rs.get(1).passed, "好规则不受坏规则影响");
        assertTrue(Evaluator.allPassed(rs), "一个数据不足 + 一个达成 → 全部通过");
    }

    /** 深一点的验收:一条未达成就让 allPassed 为假（"没达标"看得见）。 */
    @Test
    void allPassedFalseWhenActuallyFailed() {
        Bucket total = withNetSamples();
        Sla r = rule("P95", "p95", "lt");
        r.thresholdMs = 1;
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 10).evaluate(total);
        assertFalse(Evaluator.allPassed(rs));
        int[] s = Evaluator.summary(rs);
        assertEquals(0, s[0]);
        assertEquals(1, s[1], "未达成 1 条");
        assertEquals(0, s[2]);
    }

    /** formatValue:ms 类整数毫秒（小数毫秒是伪精度）、iterations 整数。 */
    @Test
    void formatValueShapes() {
        assertEquals("3.14ms".replace("3.14", "3"), Evaluator.formatValue("p95", 2.6));
        assertEquals("150ms", Evaluator.formatValue("p95", 150.4));
        assertEquals("1500", Evaluator.formatValue("iterations", 1500));
        assertEquals("42.5 TPS", Evaluator.formatValue("tps", 42.5));
        assertEquals("0.50%", Evaluator.formatValue("errorRate", 0.005));
    }

    /** 深一点:elapsed<=0 时 TPS 报数据不足,不是算成 0 或除零。 */
    @Test
    void tpsWithZeroElapsedIsInsufficient() {
        Bucket total = new Bucket();
        total.iterations.set(100);
        Sla r = rule("TPS", "tps", "gt");
        r.threshold = 10;
        List<Evaluator.Result> rs = new Evaluator(List.of(r), 0).evaluate(total);
        assertTrue(rs.get(0).insufficient);
        assertEquals("-", rs.get(0).actual);
    }

    private static Bucket withNetSamples() {
        Bucket total = new Bucket();
        // 20 个 3ms 样本:够 10 个门槛,P95 仍是 3ms
        for (int i = 0; i < 20; i++) {
            total.netMs.add(3);
        }
        total.iterations.set(20);
        return total;
    }

    private static Sla rule(String name, String metric, String comparator) {
        Sla r = new Sla();
        r.name = name;
        r.metric = metric;
        r.comparator = comparator;
        return r;
    }
}