package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ScriptElementOps} 的**结构边缘**（TD-1 第十七批）：移动的首尾拒绝、
 * 容器解析的三条分支（无 TestPlan 拒绝 / TestPlan 无相邻 hashTree 时**现建容器**）。
 *
 * <p>纯 DOM（不接 DB）。**寻址口径**（`JmxElements.at`）：地址 = 元件在父 hashTree 里
 * **全部元素子节点**（含 hashTree）的序号——故「在 ThreadGroup 前插一个空 hashTree」后，
 * 它的地址从 `0/0` 变 `0/1`（本文件的孤儿树用例依赖这一点）。</p>
 *
 * @author aspinacher
 * @since 2026-11-13
 */
class ScriptElementOpsEdgeTests {

    private static final String JMX = """
            <?xml version="1.0" encoding="UTF-8"?>
            <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
              <hashTree>
                <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="冒烟压测" enabled="true"/>
                <hashTree>
                  <ThreadGroup testclass="ThreadGroup" testname="登录线程组" enabled="true"/>
                  <hashTree>
                    <HTTPSamplerProxy testclass="HTTPSamplerProxy" testname="登录请求" enabled="true"/>
                    <hashTree/>
                  </hashTree>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    private static Document doc() throws Exception {
        return Jmx.parse(JMX);
    }

    /** 无 TestPlan 的畸形脚本：外层 hashTree 里只有一个空 hashTree。 */
    private static Document noPlanDoc() throws Exception {
        return Jmx.parse("""
                <?xml version="1.0" encoding="UTF-8"?>
                <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
                  <hashTree>
                    <hashTree/>
                  </hashTree>
                </jmeterTestPlan>
                """);
    }

    /** TestPlan 存在但**没有相邻 hashTree**（容器缺失的裸计划）。 */
    private static Document planWithoutTreeDoc() throws Exception {
        return Jmx.parse("""
                <?xml version="1.0" encoding="UTF-8"?>
                <jmeterTestPlan version="1.2" properties="5.0" jmeter="5.6.3">
                  <hashTree>
                    <TestPlan guiclass="TestPlanGui" testclass="TestPlan" testname="裸计划" enabled="true"/>
                  </hashTree>
                </jmeterTestPlan>
                """);
    }

    /** 标准脚本 + 在 ThreadGroup **前面**插一个空 hashTree（孤儿树）。寻址不计 hashTree ⇒ TG 仍是 0/0。 */
    private static Document docWithOrphanLeadingTree() throws Exception {
        Document doc = doc();
        Element group = JmxElements.at(doc, "0/0");
        Element orphan = doc.createElement("hashTree");
        group.getParentNode().insertBefore(orphan, group);
        return doc;
    }

    @Test
    void moveUpWhenLeadingSiblingIsBareTree() throws Exception {
        // 前邻是裸 hashTree、但它前面再无元件 ⇒ 仍是「已经在最前」（216 的空 prevElement 分支）
        Document doc = docWithOrphanLeadingTree();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ScriptElementOps.move(doc, "0/0", true));
        assertTrue(ex.getMessage().contains("已经在最前"), ex.getMessage());
    }

    @Test
    void moveDownAtTailRejected() throws Exception {
        // 取样器是容器里最后一个元件（其后再无兄弟）⇒ 下移拒绝（227）
        Document doc = doc();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ScriptElementOps.move(doc, "0/0/0", false));
        assertTrue(ex.getMessage().contains("已经在最后"), ex.getMessage());
    }

    @Test
    void addIntoDocWithoutTestPlanRejected() throws Exception {
        // 连 TestPlan 都没有 ⇒ 无处挂容器，显式拒绝（295-296）
        Document doc = noPlanDoc();
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> ScriptElementOps.add(doc, null, "thread-group"));
        assertTrue(ex.getMessage().contains("脚本里没有测试计划"), ex.getMessage());
    }

    @Test
    void addCreatesContainerWhenPlanHasNoTree() throws Exception {
        // TestPlan 在但没有相邻 hashTree ⇒ 现建容器再挂元件（300-301）
        Document doc = planWithoutTreeDoc();
        int treesBefore = doc.getElementsByTagName("hashTree").getLength();
        String note = ScriptElementOps.add(doc, null, "thread-group");
        assertNotNull(note);
        assertEquals(treesBefore + 2, doc.getElementsByTagName("hashTree").getLength(),
                "现建容器 + 新元件自带的子 hashTree");
        // 新容器紧随 TestPlan，且里面挂上了新元件
        Element plan = (Element) doc.getElementsByTagName("TestPlan").item(0);
        Element created = (Element) plan.getNextSibling();
        assertEquals("hashTree", created.getTagName());
        assertEquals(1, created.getElementsByTagName("ThreadGroup").getLength(), "新元件挂进现建容器");
    }
}
