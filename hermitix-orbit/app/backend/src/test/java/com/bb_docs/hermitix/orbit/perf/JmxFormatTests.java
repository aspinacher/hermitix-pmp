package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 监听器格式化：**白名单以外的移除、缺查看结果树就补一个**。
 *
 * <p>重点在 JMX 的结构约束：元素与紧跟的 `hashTree` **成对**，删元素必须连兄弟 `hashTree` 一起删，
 * 否则脚本结构就坏了——所以这里既断言"删干净了"，也断言"线程组还在、能重新解析"。</p>
 */
class JmxFormatTests {

    /** 没有查看结果树，只有汇总报告 */
    private static final String ONLY_SUMMARY = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
              <hashTree>
                <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="冒烟" enabled="true"/>
                <hashTree>
                  <ThreadGroup testclass="ThreadGroup" testname="登录线程组" enabled="true"/>
                  <hashTree/>
                  <ResultCollector guiclass="SummaryReport" testclass="ResultCollector" testname="汇总报告" enabled="true"/>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    /** 已有查看结果树，另有一个白名单外的 BackendListener */
    private static final String TREE_AND_BACKEND = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
              <hashTree>
                <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="冒烟" enabled="true"/>
                <hashTree>
                  <ThreadGroup testclass="ThreadGroup" testname="登录线程组" enabled="true"/>
                  <hashTree/>
                  <ResultCollector guiclass="ViewResultsFullVisualizer" testclass="ResultCollector" testname="查看结果树" enabled="true"/>
                  <hashTree/>
                  <BackendListener guiclass="BackendListenerGui" testclass="BackendListener" testname="Grafana" enabled="true"/>
                  <hashTree/>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    @Test
    void removesNonWhitelistedListenerAndAddsViewResultsTree() throws Exception {
        JmxFormat.Result result = JmxFormat.normalize(ONLY_SUMMARY, List.of(JmxFormat.DEFAULT_WHITELIST));

        assertEquals(List.of("汇总报告"), result.removed());
        assertTrue(result.addedViewResultsTree(), "缺查看结果树应自动补一个");
        assertTrue(result.changed());

        Document doc = Jmx.parse(result.xml());
        assertEquals(0, doc.getElementsByTagName("SummaryReport").getLength(), "白名单外的监听器应被移除");
        NodeList collectors = doc.getElementsByTagName("ResultCollector");
        assertEquals(1, collectors.getLength());
        assertEquals("ViewResultsFullVisualizer",
                Jmx.attr((Element) collectors.item(0), "guiclass"));
        assertEquals(1, doc.getElementsByTagName("ThreadGroup").getLength(), "线程组不能被误删");
        assertEquals(1, ParseJmx.parseGroups(result.xml()).size(), "格式化后仍要能解析出线程组");
    }

    @Test
    void keepsWhitelistedTreeAndRemovesOthers() throws Exception {
        JmxFormat.Result result = JmxFormat.normalize(TREE_AND_BACKEND, List.of(JmxFormat.DEFAULT_WHITELIST));

        assertEquals(List.of("Grafana"), result.removed());
        assertFalse(result.addedViewResultsTree(), "已有查看结果树就不该再加");

        Document doc = Jmx.parse(result.xml());
        assertEquals(0, doc.getElementsByTagName("BackendListener").getLength());
        assertEquals(1, doc.getElementsByTagName("ResultCollector").getLength(), "查看结果树只能有一个");
    }

    @Test
    void respectsConfiguredWhitelist() throws Exception {
        List<String> whitelist = List.of("ViewResultsFullVisualizer", "BackendListenerGui");
        JmxFormat.Result result = JmxFormat.normalize(TREE_AND_BACKEND, whitelist);

        assertFalse(result.changed(), "白名单里都放行时不应改动脚本");
        assertEquals(TREE_AND_BACKEND, result.xml());
    }
}
