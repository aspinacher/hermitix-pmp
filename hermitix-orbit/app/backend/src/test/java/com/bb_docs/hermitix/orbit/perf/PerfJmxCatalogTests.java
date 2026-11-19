package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 元件目录（右键「添加」的菜单来源）的**结构自检**。
 *
 * <p>目录里上百个元件模板是手写的 XML，最容易出的错是「根标签与 `testclass` 不一致」「GUI 类留空」
 * 「类别 / 父种类写错」——这类错误 DOM 解析不出来，只有 JMeter 加载时才会炸。这里把可静态检查的部分
 * 全查一遍：每个模板都能解析、根标签 = `testclass`、`guiclass` 非空、父种类是已知值、
 * 类别到种类的映射与 {@link PerfJmxCatalog#kindOf} 对得上。</p>
 */
class PerfJmxCatalogTests {

    /** 类别 → 期望的种类。 */
    private static final Map<String, String> KIND_BY_CATEGORY = Map.of(
            "线程(用户)", PerfJmxCatalog.K_THREAD,
            "取样器", PerfJmxCatalog.K_SAMPLER,
            "逻辑控制器", PerfJmxCatalog.K_CONTROLLER,
            "前置处理器", PerfJmxCatalog.K_PRE,
            "后置处理器", PerfJmxCatalog.K_POST,
            "断言", PerfJmxCatalog.K_ASSERT,
            "定时器", PerfJmxCatalog.K_TIMER,
            "测试片段", PerfJmxCatalog.K_FRAGMENT,
            "配置元件", PerfJmxCatalog.K_CONFIG,
            "监听器", PerfJmxCatalog.K_LISTENER);

    private static final Set<String> KNOWN_PARENTS = Set.of(
            PerfJmxCatalog.K_PLAN, PerfJmxCatalog.K_THREAD, PerfJmxCatalog.K_FRAGMENT,
            PerfJmxCatalog.K_SAMPLER, PerfJmxCatalog.K_CONTROLLER, PerfJmxCatalog.K_CONFIG,
            PerfJmxCatalog.K_LISTENER, PerfJmxCatalog.K_ASSERT, PerfJmxCatalog.K_TIMER,
            PerfJmxCatalog.K_PRE, PerfJmxCatalog.K_POST);

    @Test
    void everyTemplateIsWellFormedAndSelfConsistent() throws Exception {
        List<Map<String, Object>> listing = PerfJmxCatalog.listing();
        assertTrue(listing.size() >= 90, "目录应有足够多的元件，实际 " + listing.size());

        for (Map<String, Object> entry : listing) {
            String key = String.valueOf(entry.get("key"));
            PerfJmxCatalog.Item item = PerfJmxCatalog.get(key);
            assertNotNull(item, "listing 里的 key 必须能取到目录项：" + key);

            // 模板能解析；根标签 = testclass；guiclass 非空（否则 JMeter 打开时给不出属性面板）
            Element root = PerfJmxCatalog.element(Jmx.parse("<jmeterTestPlan/>"), key);
            assertNotNull(root, "元件模板应能解析出根元素：" + key);
            String testClass = item.xml().trim().replaceAll("^<", "").split("[\\s/>]")[0];
            assertEquals(testClass, root.getAttribute("testclass"),
                    "根标签与 testclass 应一致（" + key + "）");
            assertFalse(root.getAttribute("guiclass").isBlank(), "guiclass 不能为空（" + key + "）");
            assertFalse(root.getAttribute("testname").isBlank(), "testname 不能为空（" + key + "）");

            // 类别与父种类合法
            assertEquals(KIND_BY_CATEGORY.get(item.category()), PerfJmxCatalog.kindOf(testClass),
                    "类别 → 种类映射应与 kindOf 一致（" + key + "）");
            assertFalse(item.parents().isEmpty(), "每个元件都要声明能挂在哪些父元件下（" + key + "）");
            item.parents().forEach(parent -> assertTrue(KNOWN_PARENTS.contains(parent),
                    "父种类应是已知值：" + parent + "（" + key + "）"));
        }
    }

    @Test
    void kindRulesMatchJmeter() {
        // 测试计划不在目录里（它不能被「添加」），单独认
        assertEquals(PerfJmxCatalog.K_PLAN, PerfJmxCatalog.kindOf("TestPlan"));
        // 认不出的返回 null —— 前端据此不显示「添加」子菜单（宁可少给，也不给错）
        assertEquals(null, PerfJmxCatalog.kindOf("SomeUnknownThing"));

        // 取样器：只能挂在 线程组 / 控制器 / 测试片段 下（取样器下不能再挂取样器）
        PerfJmxCatalog.Item http = PerfJmxCatalog.get("http");
        assertNotNull(http);
        assertTrue(http.under(PerfJmxCatalog.K_THREAD) && http.under(PerfJmxCatalog.K_CONTROLLER)
                && http.under(PerfJmxCatalog.K_FRAGMENT));
        assertFalse(http.under(PerfJmxCatalog.K_SAMPLER) || http.under(PerfJmxCatalog.K_PLAN));

        // 断言 / 定时器：线程组 / 控制器 / 测试片段 / **取样器**下都能挂
        PerfJmxCatalog.Item assertItem = PerfJmxCatalog.get("response-assert");
        assertNotNull(assertItem);
        assertTrue(assertItem.under(PerfJmxCatalog.K_SAMPLER) && assertItem.under(PerfJmxCatalog.K_THREAD));
        assertFalse(assertItem.under(PerfJmxCatalog.K_PLAN));

        // 线程组：**只能挂在测试计划下**——线程组是顶层容器，不嵌套线程组（S-17）
        PerfJmxCatalog.Item thread = PerfJmxCatalog.get("thread-group");
        assertNotNull(thread);
        assertTrue(thread.under(PerfJmxCatalog.K_PLAN));
        assertFalse(thread.under(PerfJmxCatalog.K_THREAD), "线程组下不应能再挂线程组");
        assertFalse(thread.under(PerfJmxCatalog.K_SAMPLER));
    }
}
