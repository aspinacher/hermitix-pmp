package com.bb_docs.hermitix.seed.service.exec;

import com.bb_docs.hermitix.seed.service.exec.NodeRegistry.Node;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 节点表（见 docs/30 §7）：解析、轮询、熔断与恢复。
 *
 * <p>熔断这一层不测就等于没有——它只在**连续失败**时才动手，而真实网络下
 * 很难稳定构造那种场景。
 */
class NodeRegistryTest {

    private static NodeRegistry two() {
        return NodeRegistry.from(new java.util.LinkedHashMap<>() {
            {
                put("nodeA", java.util.Map.of("url", "http://a:8081", "capacity", 2));
                put("nodeB", "http://b:8081");   // 简写：只给地址
            }
        });
    }

    @Test
    void parsesBothLongAndShortForm() {
        NodeRegistry r = two();
        assertEquals(2, r.all().size());
        assertEquals("http://a:8081", r.find("nodeA").url());
        assertEquals(2, r.find("nodeA").capacity());
        assertEquals("http://b:8081", r.find("nodeB").url());
        assertEquals(1, r.find("nodeB").capacity(), "简写形态容量缺省 1");
    }

    @Test
    void missingUrlIsRejectedUpFront() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> NodeRegistry.from(java.util.Map.of("bad", java.util.Map.of("capacity", 1))));
        assertTrue(ex.getMessage().contains("url"), ex.getMessage());
    }

    @Test
    void emptySectionMeansLocalOnly() {
        assertTrue(NodeRegistry.from(null).isEmpty());
        assertNull(NodeRegistry.from(null).next(), "没有节点时 next() 返回 null，由调用方决定退回本地");
    }

    /**
     * 轮询按**配置书写顺序**稳定轮转，别让同批任务全挤到一台。
     *
     * <p>刻意把两个节点按「id 逆序」声明：若哪天有人改成"按 id 排序"，
     * 这个用例立刻红——顺序由 {@code nodes:} 的写法决定是约定，
     * 变更要让人知道。（此前代码注释与文档都写的是"按 id 排序后轮转"，
     * 而实际一直按配置顺序，2026-11-11 用此探针测出并改正描述。）
     */
    @Test
    void nextRotatesInConfiguredOrder() {
        NodeRegistry r = NodeRegistry.from(new java.util.LinkedHashMap<>() {
            {
                put("nodeZ", "http://z:8081");
                put("nodeA", "http://a:8081");
            }
        });
        List<String> picked = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            picked.add(r.next().id());
        }
        assertEquals(List.of("nodeZ", "nodeA", "nodeZ", "nodeA"), picked);
    }

    /** 连续失败 3 次才摘除——单次抖动不该把节点踢掉。 */
    @Test
    void nodeIsRemovedOnlyAfterThreeConsecutiveFailures() {
        NodeRegistry r = two();
        r.markFailure("nodeA");
        assertTrue(r.healthy("nodeA"), "失败 1 次不该摘除");
        r.markFailure("nodeA");
        assertTrue(r.healthy("nodeA"), "失败 2 次也不该摘除");
        r.markFailure("nodeA");
        assertFalse(r.healthy("nodeA"), "连续 3 次失败应摘除");

        List<Node> usable = r.available();
        assertEquals(1, usable.size());
        assertEquals("nodeB", usable.get(0).id(), "摘除的节点不该再被派发");
    }

    /** 一次成功即清零并加回——摘除是可恢复的，不是死刑。 */
    @Test
    void singleSuccessRestoresNode() {
        NodeRegistry r = two();
        r.markFailure("nodeA");
        r.markFailure("nodeA");
        r.markFailure("nodeA");
        assertFalse(r.healthy("nodeA"));

        r.markSuccess("nodeA");
        assertTrue(r.healthy("nodeA"), "成功一次应恢复");
        assertEquals(0, r.strikes("nodeA"), "恢复后失败计数清零");
    }

    /** 中间夹一次成功，计数要从零开始——否则三次分散失败也会被误摘。 */
    @Test
    void successBetweenFailuresResetsTheCount() {
        NodeRegistry r = two();
        r.markFailure("nodeA");
        r.markFailure("nodeA");
        r.markSuccess("nodeA");
        r.markFailure("nodeA");
        r.markFailure("nodeA");
        assertTrue(r.healthy("nodeA"), "失败计数应被中间的成功清零，不会累计到 3");
    }

    @Test
    void executorForUnknownIdListsKnownOnes() {
        NodeRegistry r = two();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> r.executorFor("nodeZ"));
        assertTrue(ex.getMessage().contains("nodeZ"), ex.getMessage());
        assertTrue(ex.getMessage().contains("nodeA") && ex.getMessage().contains("nodeB"),
                "报错应列出已有 id，用户才好对照拼写：" + ex.getMessage());
    }

    @Test
    void executorForRemovedNodeSaysWhy() {
        NodeRegistry r = two();
        r.markFailure("nodeA");
        r.markFailure("nodeA");
        r.markFailure("nodeA");
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> r.executorFor("nodeA"));
        assertTrue(ex.getMessage().contains("已被摘除"), ex.getMessage());
        assertTrue(ex.getMessage().contains("自动恢复"), "应说明怎么恢复：" + ex.getMessage());
    }

    @Test
    void executorForKnownNodeBuildsHttpExecutor() {
        NodeRegistry r = two();
        assertNotNull(r.executorFor("nodeA"));
    }

    /**
     * 坏配置必须在**配置期**就报错，不能洗掉默认值后留到运行时才炸。
     *
     * <p>实测三种典型手误都会被静默吞掉：capacity 非数字、capacity 负数、
     * url 缺协议前缀。吞掉的后果是用户以为配好了，真跑起来报「无法连接执行节点」，
     * 离真正的病因（配置写错）很远。每条报错都要点名「哪个节点、哪个字段、为什么」。
     */
    @Test
    void malformedNodeConfigFailsAtParseTime() {
        // capacity 非数字
        IllegalArgumentException e1 = assertThrows(IllegalArgumentException.class,
                () -> NodeRegistry.from(java.util.Map.of("nodeA",
                        java.util.Map.of("url", "http://a:8081", "capacity", "abc"))));
        assertTrue(e1.getMessage().contains("capacity"), e1.getMessage());
        assertTrue(e1.getMessage().contains("nodeA"), e1.getMessage());

        // capacity 负数
        IllegalArgumentException e2 = assertThrows(IllegalArgumentException.class,
                () -> NodeRegistry.from(java.util.Map.of("nodeA",
                        java.util.Map.of("url", "http://a:8081", "capacity", -5))));
        assertTrue(e2.getMessage().contains("≥ 1"), e2.getMessage());

        // url 缺协议前缀（手滑写成端口号）
        IllegalArgumentException e3 = assertThrows(IllegalArgumentException.class,
                () -> NodeRegistry.from(java.util.Map.of("nodeA", 8081)));
        assertTrue(e3.getMessage().contains("协议前缀"), e3.getMessage());

        // url 缺失
        IllegalArgumentException e4 = assertThrows(IllegalArgumentException.class,
                () -> NodeRegistry.from(java.util.Map.of("nodeA", java.util.Map.of("capacity", 2))));
        assertTrue(e4.getMessage().contains("缺少 url"), e4.getMessage());
    }

    /** 合法配置（含数字型 capacity 与字符串型 capacity）都应正常解析。 */
    @Test
    void wellFormedNodeConfigParses() {
        NodeRegistry r = NodeRegistry.from(new java.util.LinkedHashMap<>() {
            {
                put("nodeA", java.util.Map.of("url", "http://a:8081", "capacity", 4));
                put("nodeB", java.util.Map.of("url", "https://b:8443", "capacity", "2"));
                put("nodeC", "http://c:9000");
            }
        });
        assertEquals(3, r.all().size());
        assertEquals(4, r.find("nodeA").capacity());
        assertEquals(2, r.find("nodeB").capacity(), "字符串型数字也应接受");
        assertEquals(1, r.find("nodeC").capacity(), "简写形态容量缺省 1");
        assertEquals("https://b:8443", r.find("nodeB").url(), "https 也要认");
    }

    /**
     * **熔断需要 3 次「连续」失败——本测试记录为什么 CLI 路径上攒不到。**
     *
     * <p>实测（2026-11-11，docs/26 §39）：CLAUDE.md 原写「节点连续失败 3 次熔断、
     * 一次成功恢复」，但配一个不可达节点 + `--executor nodes` 连跑三次 run，
     * 三次都失败在同一句「无法连接执行节点」上，第二次并不会跳过它。
     *
     * <p>两个原因夹起来使门槛永远达不到：① `RunService` 任一任务失败即整运行中止，
     * 于是一次运行最多产生 **1 次**失败记账；② `NodeRegistry` 每次 run 都按
     * `nodes:` 重建（`config.nodes()`），记账不跨运行保留。
     *
     * <p>这条断言的是**机制本身的正确语义**（本类上面几条已在守），
     * 并把这个"不可达"事实钉在这里：**谁要是让 dispatch 支持重试、
     * 或让注册表跨运行持久，这里就该配合加一条"跑满 3 次失败后果真摘除"的用例。**
     * 在那之前， docs/26 §39 的结论（CLI 路径不可达）以本条为证。
     */
    @Test
    void breakerNeedsThreeConsecutiveFailuresAndOneRunGivesAtMostOne() {
        NodeRegistry r = two();

        // 一次运行最坏情况：唯一那个任务失败 → 记 1 次 → 距摘除还差 2 次
        r.markFailure("nodeA");
        assertEquals(1, r.strikes("nodeA"), "一次运行最多记 1 次失败");
        assertTrue(r.healthy("nodeA"), "只失败 1 次绝不该摘除");

        // 而"记账不跨运行"意味着：重建注册表等于从零开始
        NodeRegistry nextRun = NodeRegistry.from(new java.util.LinkedHashMap<>() {
            {
                put("nodeA", java.util.Map.of("url", "http://127.0.0.1:19999"));
                put("nodeB", "http://127.0.0.1:18081");
            }
        });
        assertEquals(0, nextRun.strikes("nodeA"),
                "每次 run 都重建注册表，上一轮的失败计数不带过来——所以攒不到 3 次");
        assertTrue(nextRun.healthy("nodeA"), "重建后节点又是健康的（尽管它仍连不上）");
    }
}
