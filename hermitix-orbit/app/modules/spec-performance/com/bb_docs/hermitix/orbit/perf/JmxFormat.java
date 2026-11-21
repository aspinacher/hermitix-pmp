package com.bb_docs.hermitix.orbit.perf;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

/**
 * `.jmx` 的**格式化**：把「监听器」收敛到白名单（默认只留**查看结果树**）。
 *
 * <p>规则：</p>
 * <ol>
 *   <li>**白名单以外的监听器一律移除**——监听器是"看结果"用的（`ResultCollector` / `*Listener` /
 *       `*Visualizer`），压测机上留着只会吃内存、写大盘文件；</li>
 *   <li>**没有「查看结果树」就自动补一个**——结果要有落点，人工排查也方便。</li>
 * </ol>
 *
 * <p>白名单来自基础配置 `perf.listener.whitelist`（逗号分隔的 **guiclass 或标签名**），
 * 由 {@link PerfSettingsGet} / {@link PerfSettingsSave} 读写。</p>
 *
 * <p>注意 JMeter 的 `.jmx` 结构：元素在父 `hashTree` 里总是「元素 + 紧跟一个 `hashTree`」成对出现，
 * 所以删元素必须**连它的兄弟 `hashTree` 一起删**，否则脚本结构就坏了。</p>
 */
final class JmxFormat {

    /** 默认白名单：只留查看结果树 */
    static final String DEFAULT_WHITELIST = "ViewResultsFullVisualizer";

    /** 基础配置键：监听器白名单 */
    static final String WHITELIST_KEY = "perf.listener.whitelist";

    /** 查看结果树标签（用于判重与展示） */
    private static final String VIEW_RESULTS_TREE_GUICLASS = "ViewResultsFullVisualizer";

    /**
     * 查看结果树的标准定义（与在 JMeter 里手动加一个「查看结果树」等价）。
     *
     * <p>`objProp/saveConfig` 决定哪些字段落盘：默认与 JMeter 一致——留响应数据关掉（省内存），
     * 保留时间/耗时/成功与否/标签/线程名等关键字段。</p>
     */
    private static final String VIEW_RESULTS_TREE =
            "<ResultCollector guiclass=\"ViewResultsFullVisualizer\" testclass=\"ResultCollector\" "
                    + "testname=\"查看结果树\" enabled=\"true\">"
                    + "<boolProp name=\"ResultCollector.error_logging\">false</boolProp>"
                    + "<objProp><name>saveConfig</name><value class=\"SampleSaveConfiguration\">"
                    + "<time>true</time><latency>true</latency><timestamp>true</timestamp><success>true</success>"
                    + "<label>true</label><code>true</code><message>true</message><threadName>true</threadName>"
                    + "<dataType>true</dataType><encoding>false</encoding><assertions>true</assertions>"
                    + "<subresults>true</subresults><responseData>false</responseData>"
                    + "<samplerData>false</samplerData><xml>false</xml><fieldNames>true</fieldNames>"
                    + "<responseHeaders>false</responseHeaders><requestHeaders>false</requestHeaders>"
                    + "<responseDataOnError>false</responseDataOnError>"
                    + "<saveAssertionResultsFailureMessage>true</saveAssertionResultsFailureMessage>"
                    + "<assertionsResultsToSave>0</assertionsResultsToSave><bytes>true</bytes>"
                    + "<sentBytes>true</sentBytes><url>true</url><threadCounts>true</threadCounts>"
                    + "<idleTime>true</idleTime><connectTime>true</connectTime>"
                    + "</value></objProp><stringProp name=\"filename\"></stringProp></ResultCollector>";

    private JmxFormat() {
    }

    /** 格式化结果：规范化后的脚本 + 改了什么（给界面提示用）。 */
    record Result(String xml, List<String> removed, boolean addedViewResultsTree) {

        /** 是否真的改动了脚本（没改动就不必存新版本）。 */
        boolean changed() {
            return !removed.isEmpty() || addedViewResultsTree;
        }
    }

    /**
     * 规范化监听器：移除白名单以外的，缺查看结果树则补一个。
     *
     * @param xml 原脚本
     * @param whitelist 允许保留的监听器（guiclass 或标签名）
     * @return 规范化结果（未改动时 `xml` 原样返回）
     */
    static Result normalize(String xml, List<String> whitelist) throws Exception {
        Document doc = Jmx.parse(xml);

        List<Element> listeners = new ArrayList<>();
        NodeList all = doc.getElementsByTagName("*");
        for (int index = 0; index < all.getLength(); index++) {
            Element element = (Element) all.item(index);
            if (isListener(element)) {
                listeners.add(element);
            }
        }

        boolean hasViewResultsTree = false;
        List<String> removed = new ArrayList<>();
        for (Element listener : listeners) {
            if (VIEW_RESULTS_TREE_GUICLASS.equals(Jmx.attr(listener, "guiclass"))) {
                hasViewResultsTree = true;
            }
            if (allowed(listener, whitelist)) {
                continue;
            }
            removed.add(label(listener));
            removeWithSiblingTree(listener);
        }

        boolean added = false;
        if (!hasViewResultsTree && whitelist.contains(VIEW_RESULTS_TREE_GUICLASS)) {
            added = addViewResultsTree(doc);
        }
        String normalized = removed.isEmpty() && !added ? xml : Jmx.serialize(doc);
        return new Result(normalized, removed, added);
    }

    /** 监听器：`ResultCollector`（查看结果树/汇总报告…）、`*Listener`（BackendListener 等）、`*Visualizer`。 */
    private static boolean isListener(Element element) {
        String tag = element.getTagName();
        String guiclass = Jmx.attr(element, "guiclass");
        return "ResultCollector".equals(tag)
                || tag.endsWith("Listener")
                || (guiclass != null && guiclass.endsWith("Visualizer"));
    }

    /** 白名单命中：标签名或 guiclass 任一命中即可。 */
    private static boolean allowed(Element listener, List<String> whitelist) {
        String guiclass = Jmx.attr(listener, "guiclass");
        return whitelist.contains(listener.getTagName())
                || (guiclass != null && whitelist.contains(guiclass));
    }

    /** 人话标签（列表里显示用）：优先 testname。 */
    private static String label(Element listener) {
        String name = Jmx.attr(listener, "testname");
        return name == null || name.trim().isEmpty() ? listener.getTagName() : name.trim();
    }

    /** 删掉元素**及其兄弟 `hashTree`**（JMX 里两者成对，只删一个脚本就坏了）。 */
    private static void removeWithSiblingTree(Element element) {
        Node parent = element.getParentNode();
        Node next = element.getNextSibling();
        while (next != null && next.getNodeType() != Node.ELEMENT_NODE) {
            next = next.getNextSibling();
        }
        if (next != null && "hashTree".equals(next.getNodeName())) {
            parent.removeChild(next);
        }
        parent.removeChild(element);
    }

    /** 在顶层 hashTree 末尾补一个「查看结果树」（含其配对的空 hashTree）。 */
    private static boolean addViewResultsTree(Document doc) throws Exception {
        Element top = Jmx.firstDescendant(doc, "hashTree");
        if (top == null) {
            return false;
        }
        Document template = Jmx.parse("<hashTree>" + VIEW_RESULTS_TREE + "<hashTree/></hashTree>");
        for (Element child : Jmx.childElements(template.getDocumentElement())) {
            top.appendChild(doc.importNode(child, true));
        }
        return true;
    }
}
