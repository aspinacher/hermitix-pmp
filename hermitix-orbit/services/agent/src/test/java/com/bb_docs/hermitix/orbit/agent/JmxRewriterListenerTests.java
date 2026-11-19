package com.bb_docs.hermitix.orbit.agent;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * JmxRewriter 的**监听器统一化**单测：结果输出由平台统一挂——
 * 改写要移除脚本自带的 BackendListener（防双写）；外部引擎要把平台配置注入成 BackendListener 元件。
 */
class JmxRewriterListenerTests {

    /** 带一个脚本自带 BackendListener 的最小 JMX */
    private static final String WITH_BACKEND = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
              <hashTree>
                <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="压测" enabled="true"/>
                <hashTree>
                  <ThreadGroup guiclass="ThreadGroupGui" testclass="ThreadGroup" testname="登录线程组" enabled="true"/>
                  <hashTree/>
                  <BackendListener guiclass="BackendListenerGui" testclass="BackendListener" testname="脚本自带" enabled="true"/>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    private static int count(Document document, String tag) {
        return document.getElementsByTagName(tag).getLength();
    }

    @Test
    void 改写移除脚本自带的BackendListener() throws Exception {
        byte[] out = JmxRewriter.rewrite(WITH_BACKEND.getBytes(StandardCharsets.UTF_8),
                java.util.List.of(), java.util.Map.of(), java.util.Map.of());
        Document document = parse(out);
        assertEquals(0, count(document, "BackendListener"), "脚本自带的监听器应被移除（平台统一挂）");
        assertEquals(1, count(document, "ThreadGroup"), "线程组不能被误删");
    }

    @Test
    void 注入BackendListener带平台参数() throws Exception {
        Map<String, String> sink = new LinkedHashMap<>();
        sink.put("sinkType", "INFLUXDB");
        sink.put("endpoint", "http://influxdb:8086");
        sink.put("target", "jmeter");
        sink.put("table", "perf_sample");
        sink.put("executionId", "42");
        byte[] injected = JmxRewriter.injectBackendListener(WITH_BACKEND.getBytes(StandardCharsets.UTF_8), sink);
        Document document = parse(injected);
        assertEquals(1, count(document, "BackendListener"));
        Element listener = (Element) document.getElementsByTagName("BackendListener").item(0);
        assertNotNull(listener);
        // 元件结构与 JMeter 保存格式对齐：guiclass / testclass / arguments
        assertEquals("BackendListenerGui", listener.getAttribute("guiclass"));
        NodeList nameProps = document.getElementsByTagName("stringProp");
        boolean hasExecutionId = false;
        for (int i = 0; i < nameProps.getLength(); i++) {
            Element prop = (Element) nameProps.item(i);
            if ("Argument.value".equals(prop.getAttribute("name")) && "42".equals(prop.getTextContent())) {
                hasExecutionId = true;
            }
        }
        assertTrue(hasExecutionId, "注入的 arguments 应含 executionId=42");
    }

    @Test
    void 先移除再注入不双写() throws Exception {
        // 外部引擎链路的顺序：rewrite（清脚本自带）→ inject（挂平台配置）——结果只有一个监听器
        Map<String, String> sink = Map.of("sinkType", "MYSQL", "endpoint", "jdbc:mysql://db/perf");
        byte[] cleaned = JmxRewriter.rewrite(WITH_BACKEND.getBytes(StandardCharsets.UTF_8),
                java.util.List.of(), java.util.Map.of(), java.util.Map.of());
        byte[] injected = JmxRewriter.injectBackendListener(cleaned, sink);
        Document document = parse(injected);
        assertEquals(1, count(document, "BackendListener"), "清完再注入应恰好一个");
    }

    @Test
    void 空配置不注入() throws Exception {
        byte[] same = JmxRewriter.injectBackendListener(WITH_BACKEND.getBytes(StandardCharsets.UTF_8),
                java.util.Map.of());
        assertEquals(new String(WITH_BACKEND.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8),
                new String(same, StandardCharsets.UTF_8));
    }
}
