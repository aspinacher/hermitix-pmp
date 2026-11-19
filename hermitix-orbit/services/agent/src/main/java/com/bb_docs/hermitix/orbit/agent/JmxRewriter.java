package com.bb_docs.hermitix.orbit.agent;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JMX 改写器：把平台「压力配置」套到脚本上——线程组的线程数 / Ramp-Up / 持续时间 / 循环次数，
 * 外加场景级变量注入。**结构化改写**（DOM），不做文本替换——JMX 是 XML，文本级替换迟早咬人。
 *
 * <p>与平台侧 Jmx.java 的关系：思路同源但**独立实现、不共享类**——agent 是独立进程独立产物，
 * 跨产物共享类会造成「改一处忘另一处」的隐性耦合（插件类加载隔离也过不去）。</p>
 *
 * <p>改写规则（按线程组名匹配，匹配不到的组不动）：</p>
 * <ul>
 *   <li>users → ThreadGroup 的 ThreadGroup.num_threads</li>
 *   <li>rampUpSec → ThreadGroup.ramp_up</li>
 *   <li>mode=DURATION → 置 LoopController.continue_forever=true + duration=durationSec
 *       （并清 loops）；mode=ITERATION → continue_forever=false + loops（清 duration）</li>
 *   <li>onError=STOP → ThreadGroup.on_sample_error=stopthread（CONTINUE 则 continue）</li>
 * </ul>
 *
 * <p>场景变量注入为 User Defined Variables（挂 TestPlan 下）：压测脚本按 ${name} 引用。
 * 域名绑定 V1 转成变量 {@code host.<domain>}（脚本可引用）；真正的 hosts 级绑定（改系统解析）
 * 需要容器权限，留 V2 评估。</p>
 *
 * <p>**监听器统一由平台挂**（平台统一配置结果输出，见 ExecutionFlow/BackendSinkListener）：
 * 改写时**移除 JMX 里已有的 BackendListener 元件**——脚本自带的监听器与平台注入的重复，
 * 会把同一批样本写两遍；脚本要往别处送样本，用平台的「结果输出」配置（数据源类型 + 目标）。</p>
 */
final class JmxRewriter {

    static byte[] rewrite(byte[] jmx, List<Map<String, Object>> groups,
                          Map<String, String> env, Map<String, String> dns) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        // JMX 是平台自己上传的文件（非任意外部输入），不做 XXE 加固特性设置——
        // shade 后的 JDK 解析器对各种 feature URI 支持不一（GraalVM 实测两个标准名都不认），
        // 设了反而炸；信任边界内保持默认解析。
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document document = builder.parse(new ByteArrayInputStream(jmx));

        for (Map<String, Object> group : groups) {
            String groupName = text(group.get("groupName") != null ? group.get("groupName") : group.get("name"));
            if (groupName == null || groupName.isEmpty()) {
                continue;
            }
            Element threadGroup = findThreadGroup(document, groupName);
            if (threadGroup == null) {
                continue;
            }
            applyGroup(threadGroup, group);
        }

        if ((env != null && !env.isEmpty()) || (dns != null && !dns.isEmpty())) {
            Element testPlan = firstByProp(document, "TestPlan");
            if (testPlan != null) {
                if (env != null) {
                    for (Map.Entry<String, String> entry : env.entrySet()) {
                        appendUserVariable(document, testPlan, entry.getKey(), entry.getValue());
                    }
                }
                if (dns != null) {
                    for (Map.Entry<String, String> entry : dns.entrySet()) {
                        appendUserVariable(document, testPlan, "host." + entry.getKey(), entry.getValue());
                    }
                }
            }
        }
        removeBackendListeners(document);
        return toBytes(document);
    }

    /** 平台配置 → BackendListener 参数键（JMeter arguments 里的名字；实现类
     *  com.bb_docs.hermitix.orbit.agent.sink.HermitixBackendListenerClient 随 hermitix-orbit-jmeter-plugin.jar 分发）。 */
    private static final List<String> SINK_KEYS = List.of(
            "sinkType", "endpoint", "target", "username", "secret", "table", "columns", "batchSize", "executionId");

    /**
     * **注入**平台统一配置的 BackendListener 元件（外部引擎跑：插件 jar 已在 JMeter 的 lib/ext）。
     * 先 {@link #rewrite} 清掉脚本自带的，再把配置挂成 TestPlan 下的一个 BackendListener + hashTree
     * （arguments 元素结构照 JMeter 保存格式：argument 元素 name=键、stringProp=值）。
     * 配置为空返回原字节。
     */
    static byte[] injectBackendListener(byte[] jmx, Map<String, String> sink) throws Exception {
        if (sink == null || sink.isEmpty()) {
            return jmx;
        }
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        DocumentBuilder builder = factory.newDocumentBuilder();
        Document document = builder.parse(new ByteArrayInputStream(jmx));

        Element listener = document.createElement("BackendListener");
        listener.setAttribute("guiclass", "BackendListenerGui");
        listener.setAttribute("testclass", "BackendListener");
        listener.setAttribute("testname", "Hermitix 结果输出（平台注入）");
        listener.setAttribute("enabled", "true");
        Element argsProp = document.createElement("elementProp");
        argsProp.setAttribute("name", "arguments");
        argsProp.setAttribute("elementType", "Arguments");
        argsProp.setAttribute("guiclass", "ArgumentsPanel");
        argsProp.setAttribute("testclass", "Arguments");
        argsProp.setAttribute("testname", "User Defined Variables");
        argsProp.setAttribute("enabled", "true");
        Element collection = document.createElement("collectionProp");
        collection.setAttribute("name", "Arguments.arguments");
        for (String key : SINK_KEYS) {
            String value = sink.get(key);
            if (value == null) {
                continue;
            }
            Element argument = document.createElement("elementProp");
            argument.setAttribute("name", key);
            argument.setAttribute("elementType", "Argument");
            Element nameProp = document.createElement("stringProp");
            nameProp.setAttribute("name", "Argument.name");
            nameProp.setTextContent(key);
            Element valueProp = document.createElement("stringProp");
            valueProp.setAttribute("name", "Argument.value");
            valueProp.setTextContent(value);
            argument.appendChild(nameProp);
            argument.appendChild(valueProp);
            collection.appendChild(argument);
        }
        argsProp.appendChild(collection);
        listener.appendChild(argsProp);

        // 先清脚本自带的（调用方不必记得先 rewrite——注入本身保证「恰好一个」）
        removeBackendListeners(document);
        Element testPlan = firstByProp(document, "TestPlan");
        if (testPlan == null) {
            // 没有 TestPlan 的畸形脚本不注入（保持原样，压测照跑）
            return jmx;
        }
        testPlan.appendChild(listener);
        testPlan.appendChild(document.createElement("hashTree"));
        return toBytes(document);
    }

    /**
     * 移除 JMX 里全部 {@code BackendListener} 元件：结果输出**由平台统一挂**（执行机按任务配置注入），
     * 脚本自带的会与注入的重复——同一批样本被写两遍。不管 testname，全部清。
     */
    private static void removeBackendListeners(Document document) {
        NodeList all = document.getElementsByTagName("*");
        List<Element> doomed = new ArrayList<Element>();
        for (int i = 0; i < all.getLength(); i++) {
            Element element = (Element) all.item(i);
            if ("BackendListener".equals(element.getAttribute("testclass"))
                    || "BackendListener".equals(element.getTagName())) {
                doomed.add(element);
            }
        }
        for (Element element : doomed) {
            element.getParentNode().removeChild(element);
        }
    }

    /** 找名字匹配的 ThreadGroup：优先 testname 属性精确匹配，找不到再按「包含」匹配 */
    private static Element findThreadGroup(Document document, String groupName) {
        NodeList candidates = document.getElementsByTagName("*");
        Element exact = null;
        Element contains = null;
        for (int i = 0; i < candidates.getLength(); i++) {
            Element element = (Element) candidates.item(i);
            String tag = element.getTagName();
            if (!tag.endsWith("ThreadGroup") && !tag.contains("ThreadGroup")) {
                continue;
            }
            String testname = element.getAttribute("testname");
            if (groupName.equals(testname)) {
                exact = element;
                break;
            }
            if (contains == null && testname != null && !testname.isEmpty()
                    && (testname.contains(groupName) || groupName.contains(testname))) {
                contains = element;
            }
        }
        return exact != null ? exact : contains;
    }

    private static void applyGroup(Element threadGroup, Map<String, Object> group) {
        setStringProp(threadGroup, "ThreadGroup.num_threads", text(group.get("users")));
        setStringProp(threadGroup, "ThreadGroup.ramp_up", text(group.get("rampUpSec")));
        Object onError = group.get("onError");
        setStringProp(threadGroup, "ThreadGroup.on_sample_error",
                "STOP".equalsIgnoreCase(text(onError)) ? "stopthread" : "continue");

        String mode = text(group.get("mode"));
        Object loops = group.get("loops");
        Object duration = group.get("durationSec");
        if ("DURATION".equalsIgnoreCase(mode)) {
            // JMeter 的 duration 生效前提是 scheduler=true——只写 duration 线程组会
            // 按 loops 跑（-1 即无限循环），引擎永远不结束（真机冒烟抓到过）
            setStringProp(threadGroup, "ThreadGroup.scheduler", "true");
            setStringProp(threadGroup, "ThreadGroup.duration", duration == null ? null : text(duration));
            setStringProp(threadGroup, "LoopController.loops", "-1");
        } else {
            setStringProp(threadGroup, "ThreadGroup.scheduler", "false");
            setStringProp(threadGroup, "ThreadGroup.duration", null);
            setStringProp(threadGroup, "LoopController.loops",
                    loops == null ? null : text(loops));
        }
    }

    /** 在 ThreadGroup/LoopController 元素下设置 stringProp 的 value；value 为 null 时删除该 prop */
    private static void setStringProp(Element parent, String name, String value) {
        NodeList props = parent.getElementsByTagName("*");
        Element target = null;
        for (int i = 0; i < props.getLength(); i++) {
            Element prop = (Element) props.item(i);
            if (name.equals(prop.getAttribute("name")) && prop.hasAttribute("testname") == false
                    && ("stringProp".equals(prop.getTagName()) || "longProp".equals(prop.getTagName()))) {
                // 只处理直接持有该 name 的 prop（DOM 里 stringProp 无 testname 属性）
                target = prop;
                if (value != null) {
                    prop.setTextContent(value);
                } else {
                    prop.getParentNode().removeChild(prop);
                }
                return;
            }
        }
        if (value != null && target == null) {
            // 结构里没有这个 prop：按需补（常见于手写 JMX 未含 duration）
            Element prop = parent.getOwnerDocument().createElement("stringProp");
            prop.setAttribute("name", name);
            prop.setTextContent(value);
            parent.appendChild(prop);
        }
    }

    /** 找第一个 testclass=testname 的元素（TestPlan 节点） */
    private static Element firstByProp(Document document, String testClass) {
        NodeList all = document.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            Element element = (Element) all.item(i);
            if (testClass.equals(element.getAttribute("testclass"))) {
                return element;
            }
        }
        return null;
    }

    /** 追加一个 User Defined Variables 节点到 TestPlan（不存在则建） */
    private static void appendUserVariable(Document document, Element testPlan,
                                           String key, String value) {
        Element collection = null;
        NodeList props = testPlan.getElementsByTagName("*");
        for (int i = 0; i < props.getLength(); i++) {
            Element element = (Element) props.item(i);
            if ("Arguments".equals(element.getAttribute("testclass"))) {
                collection = element;
                break;
            }
        }
        if (collection == null) {
            collection = document.createElement("Arguments");
            collection.setAttribute("testclass", "Arguments");
            collection.setAttribute("testname", "场景变量（执行机注入）");
            collection.setAttribute("enabled", "true");
            Element args = document.createElement("collectionProp");
            args.setAttribute("name", "Arguments.arguments");
            collection.appendChild(args);
            testPlan.appendChild(collection);
        }
        Element args = (Element) collection.getElementsByTagName("collectionProp").item(0);
        Element argument = document.createElement("elementProp");
        argument.setAttribute("name", key);
        argument.setAttribute("elementType", "Argument");
        appendStringProp(document, argument, "Argument.name", key);
        appendStringProp(document, argument, "Argument.value", value);
        args.appendChild(argument);
    }

    private static void appendStringProp(Document document, Element parent, String name, String value) {
        Element prop = document.createElement("stringProp");
        prop.setAttribute("name", name);
        prop.setTextContent(value);
        parent.appendChild(prop);
    }

    private static byte[] toBytes(Document document) throws Exception {
        Transformer transformer = TransformerFactory.newInstance().newTransformer();
        transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        transformer.setOutputProperty(OutputKeys.INDENT, "no");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        transformer.transform(new DOMSource(document), new StreamResult(out));
        return out.toByteArray();
    }

    private static String text(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private JmxRewriter() {
    }
}
