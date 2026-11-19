package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * `.jmx` 解析底座 {@link Jmx} 的**读助手**：`childElements` / `firstDescendant` / `attr` /
 * `intProp` / `boolProp` / `serialize`。
 *
 * <p>这些是从脚本里"取一个数/一个开关"的唯一入口——取错（把 `abc` 当 20、把缺省当 true）
 * 会一路错到压力参数。逐分支钉住：数字只认 `-?\d+`、其余回落 null；布尔只有字面 `true` 才算真。</p>
 *
 * @author aspinacher
 * @since 2026-11-06
 */
class JmxTests {

    private static final String XML = """
            <?xml version="1.0" encoding="UTF-8"?>
            <ThreadGroup testname="标准组">
              <stringProp name="ThreadGroup.num_threads">20</stringProp>
              <stringProp name="ThreadGroup.ramp_time">abc</stringProp>
              <boolProp name="ThreadGroup.scheduler">true</boolProp>
              <boolProp name="ThreadGroup.delayedStart">false</boolProp>
            </ThreadGroup>
            """;

    private static Element group() throws Exception {
        return Jmx.parse(XML).getDocumentElement();
    }

    @Test
    void intPropParsesOnlyNumericText() throws Exception {
        Element group = group();
        assertEquals(20, Jmx.intProp(group, "ThreadGroup.num_threads"), "数字字符串 → 值");
        assertNull(Jmx.intProp(group, "ThreadGroup.ramp_time"), "非数字 → null，不抛");
        assertNull(Jmx.intProp(group, "ThreadGroup.no_such"), "没有该属性 → null");
    }

    @Test
    void boolPropIsTrueOnlyForLiteralTrue() throws Exception {
        Element group = group();
        assertTrue(Jmx.boolProp(group, "ThreadGroup.scheduler"), "字面 true → 真");
        assertEquals(false, Jmx.boolProp(group, "ThreadGroup.delayedStart"), "false → 假");
        assertEquals(false, Jmx.boolProp(group, "ThreadGroup.no_such"), "没有该属性 → 假（缺省不勾）");
    }

    @Test
    void childElementsFilterByTypeAndName() throws Exception {
        Element group = group();
        assertEquals(4, Jmx.childElements(group).size(), "四个标量子元素（文本节点跳过）");
        assertEquals(2, Jmx.childElements(group, "stringProp").size(), "按标签名过滤");
        assertEquals(0, Jmx.childElements(group, "elementProp").size(), "没有的标签名 → 空");
    }

    @Test
    void firstDescendantAttrAndSerialize() throws Exception {
        Document doc = Jmx.parse("<root><a name=\"1\"/><a name=\"2\"/></root>");
        assertEquals("1", Jmx.firstDescendant(doc, "a").getAttribute("name"), "取文档顺序第一个");
        assertNull(Jmx.firstDescendant(doc, "zzz"), "没有的标签 → null");

        Element first = Jmx.firstDescendant(doc, "a");
        assertEquals("1", Jmx.attr(first, "name"), "有该属性 → 值");
        assertNull(Jmx.attr(first, "missing"), "没有该属性 → null");

        assertTrue(Jmx.serialize(doc).contains("<a name=\"1\"/>"), "写回文本含原节点");
    }

    @Test
    void parseToleratesDtdHeaderWithoutFetchingIt() throws Exception {
        // 真实 .jmx 头部带 DTD；关掉外部 DTD/实体后应能直接解析，不联网
        Document doc = Jmx.parse("""
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE jmeterTestPlan>
                <jmeterTestPlan><hashTree/></jmeterTestPlan>
                """);
        assertEquals("jmeterTestPlan", doc.getDocumentElement().getTagName());
        assertEquals(0, Jmx.childElements(Jmx.firstDescendant(doc, "hashTree")).size(), "空 hashTree 无子元素");
    }
}
