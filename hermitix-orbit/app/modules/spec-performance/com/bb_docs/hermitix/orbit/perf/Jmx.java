package com.bb_docs.hermitix.orbit.perf;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * JMeter `.jmx` 的极简解析（JDK DOM）。
 *
 * <p>关掉外部 DTD / 实体加载：`.jmx` 头部带 DTD，联网取 DTD 既慢又有 XXE 风险。</p>
 */
final class Jmx {

    private Jmx() {
    }

    static Document parse(String xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        setFeature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd");
        setFeature(factory, "http://xml.org/sax/features/external-general-entities");
        setFeature(factory, "http://xml.org/sax/features/external-parameter-entities");
        factory.setNamespaceAware(false);
        DocumentBuilder builder = factory.newDocumentBuilder();
        builder.setEntityResolver((publicId, systemId) -> new InputSource(new StringReader("")));
        return builder.parse(new InputSource(new StringReader(xml)));
    }

    private static void setFeature(DocumentBuilderFactory factory, String feature) {
        try {
            factory.setFeature(feature, false);
        } catch (Exception ignored) {
            // 个别解析器不认这个 feature，忽略即可
        }
    }

    /** 直接子元素（只要 ELEMENT_NODE，跳过文本节点）。 */
    static List<Element> childElements(Element parent) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getChildNodes();
        for (int i = 0; i < nodes.getLength(); i++) {
            Node node = nodes.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE) {
                result.add((Element) node);
            }
        }
        return result;
    }

    /** 直接子元素里指定标签名的那些。 */
    static List<Element> childElements(Element parent, String name) {
        List<Element> result = new ArrayList<>();
        for (Element child : childElements(parent)) {
            if (name.equals(child.getTagName())) {
                result.add(child);
            }
        }
        return result;
    }

    /** 某个后代元素里首次出现的指定标签（文档顺序）。 */
    static Element firstDescendant(Document doc, String name) {
        NodeList nodes = doc.getElementsByTagName(name);
        return nodes.getLength() == 0 ? null : (Element) nodes.item(0);
    }

    static String attr(Element element, String name) {
        return element.hasAttribute(name) ? element.getAttribute(name) : null;
    }

    /** 取 stringProp(name=…) 的整数值；没有 / 非数字返回 null。 */
    static Integer intProp(Element element, String propName) {
        for (Element prop : childElements(element, "stringProp")) {
            if (propName.equals(attr(prop, "name"))) {
                String text = prop.getTextContent();
                String trimmed = text == null ? null : text.trim();
                return trimmed != null && trimmed.matches("-?\\d+") ? Integer.parseInt(trimmed) : null;
            }
        }
        return null;
    }

    /** 取 boolProp(name=…) 是否为 true。 */
    static boolean boolProp(Element element, String propName) {
        for (Element prop : childElements(element, "boolProp")) {
            if (propName.equals(attr(prop, "name"))) {
                String text = prop.getTextContent();
                return text != null && "true".equals(text.trim());
            }
        }
        return false;
    }

    /** 把 DOM 写回 `.jmx` 文本（保留声明；JMeter 3+ 的脚本没有 DTD，这里也不补）。 */
    static String serialize(Document doc) throws Exception {
        TransformerFactory factory = TransformerFactory.newInstance();
        try {
            // 缩进好看一点；个别实现不认这个属性，忽略即可
            factory.setAttribute("indent-number", 2);
        } catch (Exception ignored) {
            // ignore
        }
        Transformer transformer = factory.newTransformer();
        transformer.setOutputProperty(OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        StringWriter writer = new StringWriter();
        transformer.transform(new DOMSource(doc), new StreamResult(writer));
        return writer.toString();
    }
}
