package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 「JMX 脚本编辑器」右键菜单的**结构操作**（`POST .../scenarios/{id}/script/element/ops`，需 `scenario:manage`）。
 *
 * <p>与 {@link ScriptElementSave} 分工：那个只改**已存在元件**的属性；这里负责**增删改结构**——
 * 启用/禁用、重命名、复制、删除、**添加**（从 {@link PerfJmxCatalog} 目录挑元件）。</p>
 *
 * <p>请求体 `{op, path, key?, name?}`：</p>
 * <ul>
 *   <li>`toggle`：翻转元件的 `enabled`（右键的「启用 / 禁用」）；</li>
 *   <li>`rename`：把 `testname` 改成 `name`；</li>
 *   <li>`duplicate`：连它的子 `hashTree` 一起深拷贝，插在原元件之后，名字加「 副本」；</li>
 *   <li>`delete`：连它的子 `hashTree` 一起删除（JMeter 里两者成对，只删一个脚本就坏了）；</li>
 *   <li>`move`：与相邻元件**整对**（元件 + 它的子 hashTree）交换，`direction` 取 `up` / `down`；</li>
 *   <li>`paste`：把 `sourcePath` 元件整对深拷贝到 `path` 之下，`cut=true` 时拷完删源（剪切粘贴）；</li>
 *   <li>`add`：把目录里 `key` 的元件**加到 `path` 元件之下**（`path` 为空则加到**测试计划**之下）——
 *       并校验「该元件的允许父种类」是否包含目标节点的种类（与前端菜单同一个口径，后端再兜一次）；</li>
 *   <li>`insertParent`：**插入上级**——把 `path` 元件（含子树）装进一个新建的**逻辑控制器**里，
 *       即 JMeter 右键的「插入上级」（`key` 必须是逻辑控制器）；</li>
 *   <li>`catalog`：不改脚本，只回目录清单（给前端渲染「添加」子菜单）。</li>
 * </ul>
 *
 * <p>每次结构改动都**存成一版新脚本**（版本链是追加式的，可回滚）。异常一律返回 1004/1006，
 * 让界面刷新后重试——**不做"猜"**。</p>
 */
public class ScriptElementOps implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        long scenarioId = ctx.pathId();

        Map<String, Object> body = ctx.request.body();
        String op = PerfSupport.text(body.get("op"), "");
        if ("catalog".equals(op)) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("catalog", PerfJmxCatalog.listing());
            return ctx.ok(result);
        }

        // S-103：读**工作副本**（编辑器所见即所编；无副本回落生效版本）
        Map<String, Object> current = ScriptDraft.current(ctx, scenarioId, projectId, workType);
        if (current == null) {
            return ctx.error(1004, "还没有脚本：请先上传或保存 .jmx");
        }
        String filename = current.get("filename") == null ? "scenario.jmx" : current.get("filename").toString();

        String path = PerfSupport.text(body.get("path"), null);
        Document doc;
        try {
            doc = Jmx.parse(current.get("content").toString());
        } catch (Exception ex) {
            return ctx.error(1006, "解析脚本失败：" + ex.getMessage());
        }

        String note;
        try {
            switch (op) {
                case "toggle" -> note = toggle(doc, path);
                case "rename" -> note = rename(doc, path, PerfSupport.text(body.get("name"), null));
                case "duplicate" -> note = duplicate(doc, path);
                case "delete" -> note = delete(doc, path);
                case "move" -> note = move(doc, path, "up".equals(PerfSupport.text(body.get("direction"), "up")));
                case "paste" -> note = paste(doc, path, PerfSupport.text(body.get("sourcePath"), null),
                        Boolean.TRUE.equals(body.get("cut")));
                case "add" -> note = add(doc, path, PerfSupport.text(body.get("key"), null));
                case "insertParent" -> note = insertParent(doc, path, PerfSupport.text(body.get("key"), null));
                default -> {
                    return ctx.error(1001, "不支持的操作：" + op);
                }
            }
        } catch (IllegalArgumentException ex) {
            return ctx.error(1004, ex.getMessage());
        } catch (Exception ex) {
            return ctx.error(1006, "操作失败：" + ex.getMessage());
        }

        try {
            // S-103：落**工作副本**（不产生版本）；点「保存」才提交成版本
            ScriptDraft.write(ctx, scenarioId, filename, Jmx.serialize(doc));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("draft", true);
            result.put("note", note);
            return ctx.ok(result);
        } catch (Exception ex) {
            return ctx.error(1006, "暂存脚本失败：" + ex.getMessage());
        }
    }

    /** 启用 / 禁用：翻转 `enabled` 属性。 */
    static String toggle(Document doc, String path) {
        Element element = require(doc, path);
        boolean enabled = !"false".equals(Jmx.attr(element, "enabled"));
        element.setAttribute("enabled", enabled ? "false" : "true");
        return enabled ? "禁用元件" : "启用元件";
    }

    /** 重命名：改 `testname`。 */
    static String rename(Document doc, String path, String name) {
        Element element = require(doc, path);
        if (name == null || name.trim().isEmpty()) {
            throw new IllegalArgumentException("名称不能为空");
        }
        element.setAttribute("testname", name.trim());
        return "重命名元件";
    }

    /** 复制：连子 hashTree 一起深拷贝，插在原元件之后。 */
    static String duplicate(Document doc, String path) {
        Element element = require(doc, path);
        Node parent = element.getParentNode();
        Element subTree = PerfJmxCatalog.siblingTree(element);
        if (subTree == null) {
            // 没有子 hashTree 也要给副本补一个空的（元件+hashTree 成对）
            subTree = doc.createElement("hashTree");
            parent.insertBefore(subTree, element.getNextSibling());
        }
        Element clone = (Element) element.cloneNode(true);
        String base = Jmx.attr(element, "testname");
        clone.setAttribute("testname", (base == null || base.trim().isEmpty() ? "元件" : base.trim()) + " 副本");
        Element cloneTree = (Element) subTree.cloneNode(true);
        parent.insertBefore(clone, subTree.getNextSibling());
        parent.insertBefore(cloneTree, clone.getNextSibling());
        return "复制元件";
    }

    /** 删除：连子 hashTree 一起删。 */
    static String delete(Document doc, String path) {
        Element element = require(doc, path);
        Node parent = element.getParentNode();
        Element subTree = PerfJmxCatalog.siblingTree(element);
        if (subTree != null) {
            parent.removeChild(subTree);
        }
        parent.removeChild(element);
        return "删除元件";
    }

    /** 添加：把目录里的元件加到目标元件之下（`path` 为空则加到**测试计划**之下）。 */
    static String add(Document doc, String path, String key) throws Exception {
        PerfJmxCatalog.Item item = PerfJmxCatalog.get(key);
        if (item == null) {
            throw new IllegalArgumentException("未知的元件：" + key);
        }
        String parentKind = parentKind(doc, path);
        if (parentKind != null && !item.under(parentKind)) {
            throw new IllegalArgumentException("「" + item.label() + "」不能加在这个元件下（请选对位置）");
        }
        Element template = PerfJmxCatalog.element(doc, key);
        Element container = containerFor(doc, path);
        container.appendChild(template);
        container.appendChild(doc.createElement("hashTree"));
        return "添加元件：" + (template.getAttribute("testname").isEmpty() ? key : template.getAttribute("testname"));
    }

    /**
     * **插入上级**：把 `path` 元件（连同它的子 hashTree）装进一个**新的逻辑控制器**里。
     * JMeter 里等价于「右键元件 → 插入上级 → 某个控制器」——用来给一串元件补一层循环 / 事务。
     */
    static String insertParent(Document doc, String path, String key) throws Exception {
        PerfJmxCatalog.Item item = PerfJmxCatalog.get(key);
        if (item == null || !PerfJmxCatalog.C_LOGIC.equals(item.category())) {
            throw new IllegalArgumentException("「插入上级」只能插入逻辑控制器");
        }
        Element element = require(doc, path);
        Element subTree = PerfJmxCatalog.siblingTree(element);
        Node parent = element.getParentNode();
        Element wrapper = PerfJmxCatalog.element(doc, key);
        Element wrapperTree = doc.createElement("hashTree");
        parent.insertBefore(wrapper, element);
        parent.insertBefore(wrapperTree, element);
        // appendChild 会把节点**移**进来：原元件与它的子树都成为新控制器的孩子
        wrapperTree.appendChild(element);
        if (subTree != null) {
            wrapperTree.appendChild(subTree);
        }
        return "插入上级：" + (wrapper.getAttribute("testname").isEmpty() ? key : wrapper.getAttribute("testname"));
    }

    /** 目标位置的**父元件种类**：`path` 为空 = 测试计划（PLAN）；取不到种类返回 null（不校验）。 */
    private static String parentKind(Document doc, String path) {
        if (path == null || path.isEmpty()) {
            return PerfJmxCatalog.K_PLAN;
        }
        Element target = JmxElements.at(doc, path);
        return target == null ? null : PerfJmxCatalog.kindOf(target.getTagName());
    }

    /** 与相邻元件**整对**（元件 + 它的子 hashTree）交换：`up` 上移、否则下移。 */
    static String move(Document doc, String path, boolean up) {
        Element element = require(doc, path);
        Node parent = element.getParentNode();
        Element elementTree = PerfJmxCatalog.siblingTree(element);
        if (elementTree == null) {
            throw new IllegalArgumentException("该元件缺少子 hashTree，无法移动");
        }
        if (up) {
            Element prevTree = previousElementSibling(element);
            if (prevTree == null || !"hashTree".equals(prevTree.getNodeName())) {
                throw new IllegalArgumentException("已经在最前");
            }
            Element prevElement = previousElementSibling(prevTree);
            if (prevElement == null) {
                throw new IllegalArgumentException("已经在最前");
            }
            parent.removeChild(prevElement);
            parent.removeChild(prevTree);
            Node anchor = elementTree.getNextSibling();
            parent.insertBefore(prevElement, anchor);
            parent.insertBefore(prevTree, anchor);
            return "上移元件";
        }
        Element nextElement = nextElementSibling(elementTree);
        if (nextElement == null) {
            throw new IllegalArgumentException("已经在最后");
        }
        Element nextTree = PerfJmxCatalog.siblingTree(nextElement);
        if (nextTree == null) {
            throw new IllegalArgumentException("已经在最后");
        }
        parent.removeChild(element);
        parent.removeChild(elementTree);
        Node anchor = nextTree.getNextSibling();
        parent.insertBefore(element, anchor);
        parent.insertBefore(elementTree, anchor);
        return "下移元件";
    }

    /** 前一个**元素**兄弟（跳过空白文本节点——序列化后的脚本里有缩进空白）。 */
    private static Element previousElementSibling(Node node) {
        Node cursor = node.getPreviousSibling();
        while (cursor != null && cursor.getNodeType() != Node.ELEMENT_NODE) {
            cursor = cursor.getPreviousSibling();
        }
        return (Element) cursor;
    }

    /** 后一个**元素**兄弟（跳过空白文本节点）。 */
    private static Element nextElementSibling(Node node) {
        Node cursor = node.getNextSibling();
        while (cursor != null && cursor.getNodeType() != Node.ELEMENT_NODE) {
            cursor = cursor.getNextSibling();
        }
        return (Element) cursor;
    }

    /** 粘贴：把 `sourcePath` 元件整对深拷贝到 `path` 之下；`cut=true` 时拷完删源（剪切粘贴）。 */
    static String paste(Document doc, String path, String sourcePath, boolean cut) {
        Element source = require(doc, sourcePath);
        Node sourceParent = source.getParentNode();
        Element sourceTree = PerfJmxCatalog.siblingTree(source);
        Element copy = (Element) source.cloneNode(true);
        Element copyTree = sourceTree == null ? doc.createElement("hashTree") : (Element) sourceTree.cloneNode(true);
        Element container = containerFor(doc, path);
        container.appendChild(copy);
        container.appendChild(copyTree);
        if (cut) {
            if (sourceTree != null) {
                sourceParent.removeChild(sourceTree);
            }
            sourceParent.removeChild(source);
        }
        return cut ? "剪切粘贴元件" : "粘贴元件";
    }

    /**
     * 目标容器：`path` 元件之下的子 hashTree（没有就补一个）；
     * `path` 为空则**测试计划之下**——顶层加元件等于把它放在测试计划里，
     * 而不是丢在 `TestPlan` 的**兄弟**位置（那样 JMeter 根本不认，等于白加）。
     */
    private static Element containerFor(Document doc, String path) {
        if (path == null || path.isEmpty()) {
            Element top = Jmx.firstDescendant(doc, "hashTree");
            Element plan = null;
            if (top != null) {
                for (Element child : Jmx.childElements(top)) {
                    if (!"hashTree".equals(child.getTagName())) {
                        plan = child;
                        break;
                    }
                }
            }
            if (plan == null) {
                throw new IllegalArgumentException("脚本里没有测试计划（TestPlan）");
            }
            Element container = PerfJmxCatalog.siblingTree(plan);
            if (container == null) {
                container = doc.createElement("hashTree");
                plan.getParentNode().insertBefore(container, plan.getNextSibling());
            }
            return container;
        }
        Element target = require(doc, path);
        Element container = PerfJmxCatalog.siblingTree(target);
        if (container == null) {
            container = doc.createElement("hashTree");
            target.getParentNode().insertBefore(container, target.getNextSibling());
        }
        return container;
    }

    private static Element require(Document doc, String path) {
        if (path == null || path.isEmpty()) {
            throw new IllegalArgumentException("缺少元件地址 path");
        }
        Element element = JmxElements.at(doc, path);
        if (element == null) {
            throw new IllegalArgumentException("找不到该元件（地址 " + path + "）：脚本可能已变化，请刷新后重试");
        }
        return element;
    }
}
