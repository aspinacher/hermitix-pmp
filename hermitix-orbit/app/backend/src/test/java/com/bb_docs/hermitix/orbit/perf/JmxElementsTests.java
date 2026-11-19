package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 元件树的**读写**：地址（`id`）要能在 `tree` 与 `at` 之间对得上，改完要能读回来。
 *
 * <p>这是「JMeter 风格脚本编辑器」的地基——地址错位比界面丑严重得多（会改到别的元件）。</p>
 */
class JmxElementsTests {

    private static final String JMX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
              <hashTree>
                <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="冒烟压测" enabled="true"/>
                <hashTree>
                  <ThreadGroup testclass="ThreadGroup" testname="登录线程组" enabled="true">
                    <stringProp name="ThreadGroup.num_threads">20</stringProp>
                  </ThreadGroup>
                  <hashTree>
                    <HTTPSamplerProxy testclass="HTTPSamplerProxy" testname="登录请求" enabled="true">
                      <stringProp name="HTTPSampler.path">/login</stringProp>
                    </HTTPSamplerProxy>
                    <hashTree/>
                  </hashTree>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    @Test
    @SuppressWarnings("unchecked")
    void resolvesAddressAndUpdatesElement() throws Exception {
        List<Map<String, Object>> tree = JmxElements.tree(JMX);
        // 顶层只有一个 TestPlan；线程组在它下面（JMeter 的层级就是这样）
        assertEquals(1, tree.size());
        assertEquals("TestPlan", tree.get(0).get("type"));
        Map<String, Object> group = ((List<Map<String, Object>>) tree.get(0).get("children")).get(0);
        assertEquals("ThreadGroup", group.get("type"));
        assertEquals("登录线程组", group.get("name"));
        assertTrue(((List<Map<String, Object>>) group.get("props")).stream()
                .anyMatch(prop -> "ThreadGroup.num_threads".equals(prop.get("name"))
                        && "20".equals(prop.get("value"))));

        Map<String, Object> sampler = ((List<Map<String, Object>>) group.get("children")).get(0);
        assertEquals("HTTPSamplerProxy", sampler.get("type"));
        String path = (String) sampler.get("id");

        Document doc = Jmx.parse(JMX);
        Element element = JmxElements.at(doc, path);
        assertNotNull(element, "按地址应能找到元件");
        assertEquals("HTTPSamplerProxy", element.getTagName());

        JmxElements.apply(doc, element,
                Map.of("testname", "登录请求-改"),
                List.of(Map.of("tag", "stringProp", "name", "HTTPSampler.path", "value", "/login2")));

        List<Map<String, Object>> after = JmxElements.tree(Jmx.serialize(doc));
        Map<String, Object> groupAfter = ((List<Map<String, Object>>) after.get(0).get("children")).get(0);
        Map<String, Object> samplerAfter =
                ((List<Map<String, Object>>) groupAfter.get("children")).get(0);
        assertEquals("登录请求-改", samplerAfter.get("name"));
        assertTrue(((List<Map<String, Object>>) samplerAfter.get("props")).stream()
                        .anyMatch(prop -> "HTTPSampler.path".equals(prop.get("name")) && "/login2".equals(prop.get("value"))),
                "标量属性应被改写");

        assertNull(JmxElements.at(Jmx.parse(JMX), "9/9"), "不存在的地址应返回 null");
        assertNull(JmxElements.at(Jmx.parse(JMX), ""), "空地址应返回 null");
    }

    @Test
    void atRejectsUnusableAddresses() throws Exception {
        Document doc = Jmx.parse(JMX);
        assertNull(JmxElements.at(doc, "abc"), "非数字段 → null（不是 500）");

        String noTree = "<?xml version=\"1.0\"?><jmeterTestPlan/>";
        assertNull(JmxElements.at(Jmx.parse(noTree), "0"), "没有 hashTree → null");
        assertEquals(0, JmxElements.tree(noTree).size(), "没有 hashTree → 空树");

        String loneLeaf = "<?xml version=\"1.0\"?><jmeterTestPlan><hashTree>"
                + "<TestPlan testname=\"P\"/></hashTree></jmeterTestPlan>";
        assertNull(JmxElements.at(Jmx.parse(loneLeaf), "0/0"), "末级无子 hashTree → null");
    }

    @Test
    @SuppressWarnings("unchecked")
    void treeSkipsLeadingHashTreeAndUnnamedCollections() throws Exception {
        String odd = "<?xml version=\"1.0\"?><jmeterTestPlan><hashTree>"
                + "<hashTree/><ThreadGroup testname=\"G\"><elementProp name=\"e\"/><elementProp/></ThreadGroup>"
                + "<hashTree/></hashTree></jmeterTestPlan>";
        List<Map<String, Object>> tree = JmxElements.tree(odd);
        assertEquals(1, tree.size(), "前导 hashTree 不计入元件");
        Map<String, Object> node = tree.get(0);
        assertEquals("G", node.get("name"));
        assertEquals(0, ((List<?>) node.get("props")).size(), "非标量属性不进 props");
        assertEquals(List.of("e", "elementProp"), node.get("collections"), "无名集合回落标签名");
        assertNotNull(JmxElements.at(Jmx.parse(odd), "0"), "跳过前导 hashTree 找到元件");
    }

    @Test
    void applySkipsInvalidInputsAndCreatesMissingProps() throws Exception {
        Document doc = Jmx.parse(JMX);
        Element plan = JmxElements.at(doc, "0");

        Map<String, Object> attrs = new LinkedHashMap<>();
        attrs.put("", "ignored");      // 空键 → 跳过
        attrs.put("testname", "改了");  // 生效
        attrs.put("blank", null);      // 空值 → 跳过
        JmxElements.apply(doc, plan, attrs, null);   // props 为 null → 直接返回
        assertEquals("改了", plan.getAttribute("testname"));
        assertEquals("", plan.getAttribute("blank"), "空值不写入");

        JmxElements.apply(doc, plan, null, List.of(
                Map.of(),                                     // 缺 name → 跳过
                Map.of("name", ""),                           // 空 name → 跳过
                Map.of("tag", "bogusProp", "name", "x"),      // 非标量标签 → 跳过
                Map.of("tag", "stringProp", "name", "newProp", "value", "9")));  // 不存在 → 新建
        Element created = null;
        for (Element child : Jmx.childElements(plan, "stringProp")) {
            if ("newProp".equals(Jmx.attr(child, "name"))) {
                created = child;
            }
        }
        assertNotNull(created, "缺的标量属性被新建");
        assertEquals("9", created.getTextContent());
    }
}
