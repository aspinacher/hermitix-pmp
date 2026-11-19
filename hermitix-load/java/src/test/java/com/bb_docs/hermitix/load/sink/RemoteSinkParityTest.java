package com.bb_docs.hermitix.load.sink;

import com.bb_docs.hermitix.load.metrics.Bucket;
import com.bb_docs.hermitix.load.metrics.ErrKind;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 远程 sink（prometheus / controller）的格式与攒批口径测试。
 *
 * <p>prometheus 的文本形状必须与 Go 版 render 逐字一致：Grafana 面板与
 * 告警规则是两版共用的，形状差一个字符就查不到数。
 */
class RemoteSinkParityTest {

    /**
     * 基本行形状：{@code hermitix_<name> <value> <ts_ms>}，毫秒时间戳。
     */
    @Test
    void prometheusBasicLineShape() {
        Bucket b = new Bucket();
        b.ts = 1000;
        b.iterations.set(120);
        String text = new PrometheusSink("http://pg:9091", "job", "").render(b);
        assertTrue(text.contains("hermitix_iterations 120 1000000"),
                "值 + 毫秒时间戳，实得:\n" + text);
        assertTrue(text.contains("hermitix_error_rate 0 1000000"), "零错误率也要有");
    }

    /**
     * 单机（无 agent 标识）不能有前导逗号。
     *
     * <p>base 为空时 {@code {,stage="net"}} 是非法文本，有些解析器直接
     * 拒收整行——症状是"指标少了几个"而看不出原因。单机是默认形态，
     * 不是边缘情况。
     */
    @Test
    void prometheusNoLeadingCommaWhenBaseEmpty() {
        Bucket b = new Bucket();
        b.ts = 1;
        b.netMs.add(2.0);
        String text = new PrometheusSink("http://pg:9091", "job", "").render(b);
        assertTrue(text.contains("hermitix_net_ms{stage=\"net\"}"), text);
        assertFalse(text.contains("{,"), "空 base 不能产生前导逗号:\n" + text);
        assertFalse(text.contains("agent="), "无 agent 标识时不该有 agent 标签");
    }

    /** 有 agent 标识时 base 进 label,逗号正确拼接。 */
    @Test
    void prometheusAgentLabel() {
        Bucket b = new Bucket();
        b.ts = 1;
        b.netMs.add(2.0);
        String text = new PrometheusSink("http://pg:9091", "job", "a1").render(b);
        assertTrue(text.contains("hermitix_net_ms{agent=\"a1\",stage=\"net\"}"), text);
    }

    /** 三段耗时必须齐(Grafana 上看瓶颈就靠它们)。 */
    @Test
    void prometheusHasAllThreeStages() {
        Bucket b = new Bucket();
        b.ts = 1;
        b.composeMs.add(1);
        b.netMs.add(2);
        b.processMs.add(3);
        String text = new PrometheusSink("http://pg:9091", "job", "").render(b);
        for (String stage : new String[]{"compose", "net", "process"}) {
            assertTrue(text.contains("stage=\"" + stage + "\""), "缺 " + stage + ":\n" + text);
        }
    }

    /** 事务用 label(不给每个事务建独立 metric)。 */
    @Test
    void prometheusTxAsLabel() {
        Bucket b = new Bucket();
        b.ts = 1;
        b.addTransaction("查询", 5, ErrKind.OK);
        String text = new PrometheusSink("http://pg:9091", "job", "").render(b);
        assertTrue(text.contains("transaction=\"查询\""), text);
        assertTrue(text.contains("hermitix_tx_count{transaction=\"查询\"} 1 1000"), text);
        assertTrue(text.contains("stat=\"p95\""), text);
    }

    /**
     * controller 攒批:写够 maxBatch 就推,不满等 Close。
     *
     * <p>"每轮一个桶 + 每次推送"会把 Controller 当压力目标在打
     * (2 秒压测每秒 3000+ POST)——攒批是必须的。
     */
    @Test
    void controllerBatches() {
        List<ControllerSink.Payload> got = new ArrayList<>();
        ControllerSink s = new ControllerSink(got::add, "a1", 2);
        for (int i = 0; i < 5; i++) {
            Bucket b = new Bucket();
            b.ts = i + 1;
            b.iterations.set(1);
            s.write(b);
        }
        // 5 个桶 / maxBatch 2 → 已推 2 批(2+2),剩 1 个等 Close
        assertEquals(2, got.size(), "满了就该推");
        assertEquals(2, got.get(0).count());
        assertTrue(got.get(0).bucketsJson().startsWith("[{\"ts\":1"),
                got.get(0).bucketsJson());
        assertTrue(got.get(0).bucketsJson().endsWith("]"));
        assertEquals("a1", got.get(0).agentId());
        s.close();
        assertEquals(3, got.size(), "Close 把尾巴推出去");
        assertEquals(1, got.get(2).count());
        assertEquals(0, s.dropped(), "推送成功不该计数丢弃");
    }

    /** 推送失败:丢这一批并计数(尽力级),数据缺口必须可见。 */
    @Test
    void controllerCountsDroppedOnFailure() {
        ControllerSink s = new ControllerSink(batch -> {
            throw new RuntimeException("controller 不可达");
        }, "a1", 2);
        Bucket b = new Bucket();
        b.iterations.set(1);
        s.write(b);
        s.write(b);
        s.close();
        assertTrue(s.dropped() >= 2, "失败的桶要计数，实得 " + s.dropped());
    }
}