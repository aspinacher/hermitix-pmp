package com.bb_docs.hermitix.orbit.perf;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * `.jmx` 元件树的**读写**：把脚本按 JMeter 的方式拆成「元件 + 属性」，也支持改回去。
 *
 * <p>JMeter 的 `.jmx` 用**相邻的 hashTree** 表达父子：`element, hashTree(子), element, hashTree(子)…`，
 * 所以按两步一跳遍历；每个元件在父 hashTree 里的序号构成它的**地址**（`0`、`0/1`、`0/1/2`…），
 * 编辑时按同一地址找回去——见 {@link ScriptElementSave}。</p>
 *
 * <p>属性分三类，前端也按这三类呈现：</p>
 * <ul>
 *   <li>`attrs`：XML 属性（`testname` / `enabled` / `guiclass` / `testclass`…）；</li>
 *   <li>`props`：**标量属性**（`stringProp` / `boolProp` / `intProp` / `longProp` / `doubleProp`），可改；</li>
 *   <li>`collections`：集合/对象属性（`collectionProp` / `objProp` / `elementProp`…）——**只读**，
 *       它们是嵌套结构（如 HTTP 参数表），用表单改容易改坏，先在界面上标出来就好。</li>
 * </ul>
 */
final class JmxElements {

    /** 可当"标量属性"编辑的子元素标签。 */
    private static final List<String> SCALAR_TAGS =
            List.of("stringProp", "boolProp", "intProp", "longProp", "doubleProp");

    private JmxElements() {
    }

    /** 整棵元件树（含地址与属性）。 */
    static List<Map<String, Object>> tree(String xml) throws Exception {
        Document doc = Jmx.parse(xml);
        Element top = Jmx.firstDescendant(doc, "hashTree");
        return top == null ? List.of() : walk(top, "");
    }

    /** 按地址找元件（`0/1/2`）；找不到返回 null。地址与 {@link #tree} 里给的 `id` 一一对应。 */
    static Element at(Document doc, String path) {
        Element hashTree = Jmx.firstDescendant(doc, "hashTree");
        if (hashTree == null || path == null || path.isEmpty()) {
            return null;
        }
        String[] segments = path.split("/");
        Element element = null;
        for (int i = 0; i < segments.length; i++) {
            element = elementAt(hashTree, parseIndex(segments[i]));
            if (element == null) {
                return null;
            }
            if (i < segments.length - 1) {
                hashTree = subTreeOf(element);
                if (hashTree == null) {
                    return null;
                }
            }
        }
        return element;
    }

    /** 父 hashTree 里第 position 个元件（按「元件 + 紧随的 hashTree」成对计数）。 */
    private static Element elementAt(Element hashTree, int position) {
        if (position < 0) {
            return null;
        }
        List<Element> children = Jmx.childElements(hashTree);
        int index = 0;
        int seen = 0;
        while (index < children.size()) {
            Element element = children.get(index);
            if ("hashTree".equals(element.getTagName())) {
                index++;
                continue;
            }
            if (seen == position) {
                return element;
            }
            seen++;
            index += 2;
        }
        return null;
    }

    /** 元件的子 hashTree（紧邻的下一个元素节点）。 */
    private static Element subTreeOf(Element element) {
        org.w3c.dom.Node next = element.getNextSibling();
        while (next != null && next.getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) {
            next = next.getNextSibling();
        }
        return next != null && "hashTree".equals(next.getNodeName()) ? (Element) next : null;
    }

    private static int parseIndex(String segment) {
        try {
            return Integer.parseInt(segment.trim());
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    /** 把属性写回元件：attrs 覆盖/新增 XML 属性；props 按 `tag + name` 定位子元素改文本（没有就补一个）。 */
    static void apply(Document doc, Element element, Map<String, Object> attrs, List<Map<String, Object>> props) {
        // S-98b 遗留修复：载荷没带 guiclass 时**保留原属性**（此前覆盖式写回会把
        // 结构化编辑丢掉的 guiclass 抹掉，JMeter 5.6.3 因缺 guiclass 拒载整份脚本）。
        String keepGuiclass = attrs == null || !attrs.containsKey("guiclass") ? Jmx.attr(element, "guiclass") : null;
        if (attrs != null) {
            for (Map.Entry<String, Object> entry : attrs.entrySet()) {
                String key = entry.getKey();
                if (key == null || key.isEmpty() || entry.getValue() == null) {
                    continue;
                }
                element.setAttribute(key, entry.getValue().toString());
            }
        }
        // 数据修复兜底：testclass 在而 guiclass 缺 → 按 JMeter 惯例合成（TestPlanGui / ThreadGroupGui…）。
        if (keepGuiclass != null && !keepGuiclass.isEmpty()) {
            element.setAttribute("guiclass", keepGuiclass);
        } else if (element.getAttribute("testclass") != null && !element.getAttribute("testclass").isEmpty()
                && element.getAttribute("guiclass").isEmpty()) {
            element.setAttribute("guiclass", element.getAttribute("testclass") + "Gui");
        }
        if (props == null) {
            return;
        }
        for (Map<String, Object> prop : props) {
            String tag = prop.get("tag") == null ? "stringProp" : prop.get("tag").toString();
            String name = prop.get("name") == null ? null : prop.get("name").toString();
            if (name == null || name.isEmpty() || !SCALAR_TAGS.contains(tag)) {
                continue;
            }
            String value = prop.get("value") == null ? "" : prop.get("value").toString();
            Element target = null;
            for (Element child : Jmx.childElements(element)) {
                if (tag.equals(child.getTagName()) && name.equals(Jmx.attr(child, "name"))) {
                    target = child;
                    break;
                }
            }
            if (target == null) {
                target = doc.createElement(tag);
                target.setAttribute("name", name);
                element.appendChild(target);
            }
            target.setTextContent(value);
        }
    }

    /** 逐个元件节点（`id` = 地址，`attrs` / `props` / `collections` 见类注释）。 */
    private static List<Map<String, Object>> walk(Element hashTree, String parentPath) {
        List<Map<String, Object>> nodes = new ArrayList<>();
        List<Element> children = Jmx.childElements(hashTree);
        int index = 0;
        int position = 0;
        while (index < children.size()) {
            Element element = children.get(index);
            String tag = element.getTagName();
            if ("hashTree".equals(tag)) {
                index++;
                continue;
            }
            Element subTree = index + 1 < children.size()
                    && "hashTree".equals(children.get(index + 1).getTagName()) ? children.get(index + 1) : null;
            String path = parentPath.isEmpty() ? String.valueOf(position) : parentPath + "/" + position;

            String name = Jmx.attr(element, "testname");
            String trimmed = name == null ? null : name.trim();
            Map<String, Object> node = new LinkedHashMap<>();
            node.put("id", path);
            node.put("name", trimmed == null || trimmed.isEmpty() ? tag : trimmed);
            node.put("type", tag);
            // 元件**种类**（线程组 / 取样器 / 控制器 / 配置元件…）：前端按它过滤右键「添加」里的可选项
            node.put("kind", PerfJmxCatalog.kindOf(tag));
            node.put("enabled", !"false".equals(Jmx.attr(element, "enabled")));
            node.put("attrs", attrsOf(element));
            node.put("props", propsOf(element));
            node.put("collections", collectionsOf(element));
            node.put("children", subTree == null ? List.of() : walk(subTree, path));
            nodes.add(node);
            position++;
            index += 2;
        }
        return nodes;
    }

    private static Map<String, Object> attrsOf(Element element) {
        Map<String, Object> attrs = new LinkedHashMap<>();
        for (int i = 0; i < element.getAttributes().getLength(); i++) {
            org.w3c.dom.Node attribute = element.getAttributes().item(i);
            attrs.put(attribute.getNodeName(), attribute.getNodeValue());
        }
        return attrs;
    }

    private static List<Map<String, Object>> propsOf(Element element) {
        List<Map<String, Object>> props = new ArrayList<>();
        for (Element child : Jmx.childElements(element)) {
            if (!SCALAR_TAGS.contains(child.getTagName())) {
                continue;
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("tag", child.getTagName());
            item.put("name", Jmx.attr(child, "name"));
            item.put("value", child.getTextContent() == null ? "" : child.getTextContent().trim());
            props.add(item);
        }
        return props;
    }

    private static List<String> collectionsOf(Element element) {
        List<String> names = new ArrayList<>();
        for (Element child : Jmx.childElements(element)) {
            String tag = child.getTagName();
            if (SCALAR_TAGS.contains(tag)) {
                continue;
            }
            String name = Jmx.attr(child, "name");
            names.add(name == null || name.isEmpty() ? tag : name);
        }
        return names;
    }
}
