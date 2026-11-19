package com.bb_docs.hermitix.orbit.perf;

import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 元件**结构操作**（JMX 编辑器右键菜单的落地件）：启停、重命名、复制、删除、添加、插入上级、移动。
 *
 * <p>这些是纯 XML 操作（不接 DB、不起 HTTP），所以能成组建——也最能守住
 * 「改完的结构仍是合法 JMX」这条：结构一坏要到执行机才炸，排查链很长。</p>
 *
 * <p>覆盖对象是 TD-1 点名的首类 {@code ScriptElementOps}（178/179 行未覆盖）。
 * 为让这些纯函数可测，类的 8 个操作方法从 {@code private static} 放宽为包可见
 * <b>static</b>——它们本就无副作用（只动传入的 Document），放宽不改任何行为与调用点。</p>
 *
 * <p><b>两个踩过并记住的坑</b>：① 元件地址按 <b>/</b> 分段（{@code 0/0} 而非 {@code 0.0}）——
 * 由 {@link JmxElements#at} 决定；② DOM 的 {@code getChildNodes()} **含空白文本节点**，
 * 按下标取 {@code item()} 取到的可能是文本不是元件，要先过滤成 {@link #kids} 再比。</p>
 */
class ScriptElementOpsTests {

    /** 三层结构：测试计划 → 线程组 → 取样器（取样器带一个空 hashTree）。 */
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
                    <HTTPSamplerProxy testclass="HTTPSamplerProxy" testname="登录请求" enabled="true"/>
                    <hashTree/>
                  </hashTree>
                </hashTree>
              </hashTree>
            </jmeterTestPlan>
            """;

    /** 该脚本的地址口径：0=TestPlan → 0/0=ThreadGroup → 0/0/0=Sampler。 */
    private static final String THREAD_GROUP = "0/0";
    private static final String SAMPLER = "0/0/0";

    private static Document doc() throws Exception {
        return Jmx.parse(JMX);
    }

    /** 只取元素子节点（DOM 的 childNodes 含空白文本节点，混进来会干扰比较与下标）。 */
    private static List<Element> kids(Element parent) {
        List<Element> out = new ArrayList<>();
        for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() == Node.ELEMENT_NODE) {
                out.add((Element) node);
            }
        }
        return out;
    }

    private static Element parentOf(Element child) {
        return (Element) child.getParentNode();
    }

    private static void removeSubTree(Element el) {
        Element tree = PerfJmxCatalog.siblingTree(el);
        if (tree != null) {
            parentOf(el).removeChild(tree);
        }
    }

    /**
     * 取原元件的**副本**：插入顺序是「原元件、原子树、副本、副本的树」——
     * 所以紧邻原元件之后的是 hashTree，副本是再往后第一个**非 hashTree** 的元件。
     */
    private static Element cloneOf(Element el) {
        boolean seenOwnTree = false;
        for (Node node = el.getNextSibling(); node != null; node = node.getNextSibling()) {
            if (node.getNodeType() != Node.ELEMENT_NODE) {
                continue;
            }
            if (!seenOwnTree) {
                seenOwnTree = true;   // 跳过原元件自己的 hashTree
                continue;
            }
            return (Element) node;
        }
        return null;
    }

    // ---------- toggle ----------

    @Test
    void toggleFlipsEnabled() throws Exception {
        Document doc = doc();
        Element el = JmxElements.at(doc, SAMPLER);
        assertEquals("true", el.getAttribute("enabled"));
        assertEquals("禁用元件", ScriptElementOps.toggle(doc, SAMPLER));
        assertEquals("false", el.getAttribute("enabled"), "第一次 toggle 应翻成 false");
        assertEquals("启用元件", ScriptElementOps.toggle(doc, SAMPLER));
        assertEquals("true", el.getAttribute("enabled"), "再 toggle 应翻回 true");
    }

    @Test
    void toggleMissingElementRejected() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> ScriptElementOps.toggle(doc(), "9/9"));
    }

    // ---------- rename ----------

    @Test
    void renameSetsTestname() throws Exception {
        Document doc = doc();
        assertEquals("重命名元件", ScriptElementOps.rename(doc, SAMPLER, "  登录请求  "));
        assertEquals("登录请求", JmxElements.at(doc, SAMPLER).getAttribute("testname"), "名要 trim");
    }

    @Test
    void renameBlankNameRejected() throws Exception {
        for (String bad : new String[]{null, "", "   "}) {
            assertThrows(IllegalArgumentException.class,
                    () -> ScriptElementOps.rename(doc(), SAMPLER, bad), "空名应被拒：" + bad);
        }
    }

    // ---------- duplicate ----------

    @Test
    void duplicateCopiesElementWithItsSubTree() throws Exception {
        Document doc = doc();
        Element el = JmxElements.at(doc, SAMPLER);
        Element tree = PerfJmxCatalog.siblingTree(el);
        assertNotNull(tree);
        Element header = doc.createElement("HeaderManager");
        header.setAttribute("testname", "公共头");
        tree.appendChild(header);   // 子树非空才能验深拷贝
        Element parent = parentOf(el);
        int before = kids(parent).size();

        assertEquals("复制元件", ScriptElementOps.duplicate(doc, SAMPLER));
        assertEquals(before + 2, kids(parent).size(), "副本 + 副本的 hashTree 各一个（成对）");

        Element clone = cloneOf(el);
        assertNotNull(clone, "应产生副本");
        assertEquals("登录请求 副本", clone.getAttribute("testname"), "副本名加「 副本」");
        Element cloneTree = PerfJmxCatalog.siblingTree(clone);
        assertNotNull(cloneTree);
        assertEquals(1, kids(cloneTree).size(), "副本应带上子树内容（深拷贝）");
        assertEquals("公共头", kids(cloneTree).get(0).getAttribute("testname"));
    }

    @Test
    void duplicateFillsEmptySubTreeForPairing() throws Exception {
        Document doc = doc();
        Element el = JmxElements.at(doc, SAMPLER);
        removeSubTree(el);   // 先删掉子树：只剩元件本身
        Element parent = parentOf(el);
        int before = kids(parent).size();

        ScriptElementOps.duplicate(doc, SAMPLER);
        // +补的空 hashTree + 副本 + 副本的空 hashTree
        assertEquals(before + 3, kids(parent).size());

        Element clone = cloneOf(el);
        assertNotNull(clone);
        Element cloneTree = PerfJmxCatalog.siblingTree(clone);
        assertNotNull(cloneTree, "副本必须配一个 hashTree（元件+hashTree 成对）");
        assertEquals(0, kids(cloneTree).size());
    }

    // ---------- delete ----------

    @Test
    void deleteRemovesElementAndSubTreeTogether() throws Exception {
        Document doc = doc();
        Element el = JmxElements.at(doc, SAMPLER);
        PerfJmxCatalog.siblingTree(el).appendChild(doc.createElement("HeaderManager"));
        Element parent = parentOf(el);
        int before = kids(parent).size();

        assertEquals("删除元件", ScriptElementOps.delete(doc, SAMPLER));
        assertEquals(before - 2, kids(parent).size(), "元件与子 hashTree 成对删");
    }

    @Test
    void deleteToleratesMissingSubTree() throws Exception {
        Document doc = doc();
        Element el = JmxElements.at(doc, SAMPLER);
        removeSubTree(el);
        assertEquals("删除元件", ScriptElementOps.delete(doc, SAMPLER), "没有子树也不该炸");
    }

    // ---------- add ----------

    @Test
    void addRejectsUnknownKey() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> ScriptElementOps.add(doc(), THREAD_GROUP, "no-such-key"));
    }

    @Test
    void addUnderValidParentAddsElementAndTree() throws Exception {
        String key = firstKey(true);
        assertNotNull(key, "目录至少要有一个可添加的元件");
        Document doc = doc();
        Element groupTree = PerfJmxCatalog.siblingTree(JmxElements.at(doc, THREAD_GROUP));
        int before = kids(groupTree).size();

        String note = ScriptElementOps.add(doc, THREAD_GROUP, key);
        assertTrue(note.startsWith("添加元件："), note);
        assertEquals(before + 2, kids(groupTree).size(), "元件 + 配对的 hashTree");
    }

    // ---------- insertParent ----------

    @Test
    void insertParentOnlyAcceptsLogicController() throws Exception {
        assertThrows(IllegalArgumentException.class,
                () -> ScriptElementOps.insertParent(doc(), SAMPLER, "no-such-key"));
        String nonLogic = firstKey(false);
        if (nonLogic != null) {
            assertThrows(IllegalArgumentException.class,
                    () -> ScriptElementOps.insertParent(doc(), SAMPLER, nonLogic),
                    "非逻辑控制器不能用作上级");
        }
    }

    @Test
    void insertParentWrapsElementIntoNewController() throws Exception {
        String logic = firstKey(true);
        assertNotNull(logic, "目录里应有逻辑控制器");
        Document doc = doc();
        String note = ScriptElementOps.insertParent(doc, SAMPLER, logic);
        assertFalse(note.isEmpty());
        // 包了一层后原取样器地址必然从 0/0/0 变成 0/0/0/0
        assertNotNull(JmxElements.at(doc, "0/0/0/0"), "原元件应被套进新控制器里");
    }

    // ---------- move ----------

    @Test
    void moveSwapsWholePairs() throws Exception {
        Document doc = doc();
        // 线程组的 hashTree 下再加一个取样器，才有「上移 / 下移」可言
        Element groupTree = PerfJmxCatalog.siblingTree(JmxElements.at(doc, THREAD_GROUP));
        Element first = JmxElements.at(doc, SAMPLER);          // 登录请求
        Element second = doc.createElement("HTTPSamplerProxy");
        second.setAttribute("testname", "第二个请求");
        groupTree.appendChild(second);
        groupTree.appendChild(doc.createElement("hashTree"));
        assertEquals("登录请求", kids(groupTree).get(0).getAttribute("testname"), "初始次序");

        // 下移第一个：整对（元件 + 子树）搬到第二个之后。**地址按当前占据者解析**——
        // 此时 0/0/0 仍是「登录请求」，下移合法
        assertEquals("下移元件", ScriptElementOps.move(doc, SAMPLER, false));
        assertEquals("第二个请求", kids(groupTree).get(0).getAttribute("testname"),
                "下移后第一个应变成原来第二个");
        assertEquals(4, kids(groupTree).size(), "两个取样器仍各自带一个 hashTree（成对移动）");
        assertSame(first, kids(groupTree).get(2), "被移动的是同一个节点（不是新建一个）");

        // 上移回去：此时 0/0/0 是「第二个请求」（它已在最前，上移会报「已经在最前」），
        // 要上移被下移的那个，得用**它现在的地址** 0/0/1
        assertEquals("上移元件", ScriptElementOps.move(doc, "0/0/1", true));
        assertEquals("登录请求", kids(groupTree).get(0).getAttribute("testname"),
                "上移回去，次序复原");
    }

    // ---------- 结构改完仍是合法 JMX ----------

    @Test
    void opsLeaveParseableJmx() throws Exception {
        Document doc = doc();
        ScriptElementOps.toggle(doc, SAMPLER);
        ScriptElementOps.rename(doc, SAMPLER, "改名");
        ScriptElementOps.duplicate(doc, SAMPLER);
        assertNotNull(Jmx.parse(Jmx.serialize(doc)), "改完的脚本必须仍是合法 XML");

        Document doc2 = doc();
        ScriptElementOps.delete(doc2, SAMPLER);
        assertNotNull(Jmx.parse(Jmx.serialize(doc2)));
    }

    // ---------- 结构操作的边界分支 ----------

    @Test
    void duplicateNamesUnnamedElementAsPlainCopy() throws Exception {
        Document doc = doc();
        Element el = JmxElements.at(doc, SAMPLER);
        el.setAttribute("testname", "   ");   // 无名 → 副本回落成「元件 副本」
        assertEquals("复制元件", ScriptElementOps.duplicate(doc, SAMPLER));
        assertEquals("元件 副本", cloneOf(el).getAttribute("testname"));
    }

    @Test
    void moveGuardsMissingTreeAndEdges() throws Exception {
        // 没有子 hashTree → 无法整对移动
        Document missing = doc();
        removeSubTree(JmxElements.at(missing, SAMPLER));
        assertThrows(IllegalArgumentException.class, () -> ScriptElementOps.move(missing, SAMPLER, false));

        // 唯一的取样器已在最前 → 上移报「已经在最前」
        assertThrows(IllegalArgumentException.class, () -> ScriptElementOps.move(doc(), SAMPLER, true));

        // 末尾元件没有子树 → 下移报「已经在最后」
        Document tailDoc = doc();
        Element tgTree = PerfJmxCatalog.siblingTree(JmxElements.at(tailDoc, THREAD_GROUP));
        Element tail = tailDoc.createElement("HTTPSamplerProxy");
        tail.setAttribute("testname", "尾");
        tgTree.appendChild(tail);   // 故意不给它 hashTree
        assertThrows(IllegalArgumentException.class, () -> ScriptElementOps.move(tailDoc, SAMPLER, false));
    }

    @Test
    void moveUpSkipsWhitespaceBetweenSiblings() throws Exception {
        Document doc = doc();
        Element tgTree = PerfJmxCatalog.siblingTree(JmxElements.at(doc, THREAD_GROUP));
        Element second = doc.createElement("HTTPSamplerProxy");
        second.setAttribute("testname", "第二个");
        tgTree.appendChild(second);
        tgTree.appendChild(doc.createElement("hashTree"));
        // 在第二个之前塞一个纯文本节点，逼上移走「跳过非元素兄弟」的循环
        tgTree.insertBefore(doc.createTextNode("\n      "), second);
        assertEquals("上移元件", ScriptElementOps.move(doc, "0/0/1", true));
        assertEquals("第二个", kids(tgTree).get(0).getAttribute("testname"), "整对换到最前");
    }

    @Test
    void pasteCutRemovesSourceAndItsTree() throws Exception {
        Document doc = doc();
        Element tgTree = PerfJmxCatalog.siblingTree(JmxElements.at(doc, THREAD_GROUP));
        int before = kids(tgTree).size();   // 取样器 + 它的 hashTree
        assertEquals("剪切粘贴元件", ScriptElementOps.paste(doc, THREAD_GROUP, SAMPLER, true));
        assertEquals(before, kids(tgTree).size(), "源（元件 + 子树）搬走、副本（元件 + 子树）搬来，数量不变");
    }

    @Test
    void pasteSourceWithoutTreeAndTreelessTarget() throws Exception {
        // 源没有子树 → 副本补一个空 hashTree
        Document doc = doc();
        removeSubTree(JmxElements.at(doc, SAMPLER));
        assertEquals("粘贴元件", ScriptElementOps.paste(doc, THREAD_GROUP, SAMPLER, false));

        // 目标没有子 hashTree → 现补一个再挂
        Document doc2 = doc();
        Element tgTree = PerfJmxCatalog.siblingTree(JmxElements.at(doc2, THREAD_GROUP));
        Element target = doc2.createElement("HTTPSamplerProxy");
        target.setAttribute("testname", "无树目标");
        tgTree.appendChild(target);   // 无 hashTree
        assertNotNull(ScriptElementOps.paste(doc2, "0/0/1", SAMPLER, false));
        assertNotNull(PerfJmxCatalog.siblingTree(target), "应为无树目标补一个 hashTree");
    }

    // ---------- add：父种类与空 path ----------

    @Test
    void addUnderPlanWhenPathEmpty() throws Exception {
        Document doc = doc();
        Element planTree = PerfJmxCatalog.siblingTree(JmxElements.at(doc, "0"));   // TestPlan 的子 hashTree
        int before = kids(planTree).size();
        String note = ScriptElementOps.add(doc, null, "thread-group");
        assertTrue(note.startsWith("添加元件："), note);
        assertEquals(before + 2, kids(planTree).size(), "元件 + 配对的 hashTree 加到测试计划下");
    }

    @Test
    void addRejectsElementUnderWrongParent() throws Exception {
        // TestPlan 下只能挂线程组 / 配置元件等，挂取样器应被拒
        assertThrows(IllegalArgumentException.class, () -> ScriptElementOps.add(doc(), "0", "http"));
    }

    @Test
    void addWithUnresolvablePathFailsAtLookup() throws Exception {
        // path 取不到元件 → parentKind 返回 null（跳过校验），随后 containerFor 查不到元件报错
        assertThrows(IllegalArgumentException.class,
                () -> ScriptElementOps.add(doc(), "9/9", "thread-group"));
    }

    // ---------- require：缺地址 ----------

    @Test
    void opsRejectMissingPathAddress() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> ScriptElementOps.toggle(doc(), null));
        assertThrows(IllegalArgumentException.class, () -> ScriptElementOps.toggle(doc(), ""));
    }

    // ---------- 小工具 ----------

    /** 取目录里第一个 key；wantLogic 决定要不要逻辑控制器。 */
    private static String firstKey(boolean wantLogic) {
        for (Map<String, Object> entry : PerfJmxCatalog.listing()) {
            boolean isLogic = PerfJmxCatalog.C_LOGIC.equals(String.valueOf(entry.get("category")));
            if (isLogic == wantLogic) {
                Object key = entry.get("key");
                return key == null ? null : key.toString();
            }
        }
        return null;
    }
}
