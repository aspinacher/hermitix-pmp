package com.bb_docs.hermitix.orbit.plugin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * **插件类路径依赖的拓扑排序**（S-233）。
 *
 * <p><b>为什么必须排</b>：jar 态下每个插件一个独立 {@code URLClassLoader}，
 * 要让 A 能 {@code import} B（公共组件）的类，B 的类加载器必须作 A 的父加载器——
 * 而 B 的类加载器**要先存在**，故 B 必须**先装载**。</p>
 *
 * <p><b>成环怎么办</b>：成环时**明确报错**（不是静默丢插件、也不是死循环）——
 * 环里的插件**都装载不了**（彼此的类加载器互相需要），日志点名环上的插件，
 * 让部署的人能一眼看出是清单写错了。环外的插件照常装载。</p>
 *
 * <p><b>依赖不存在</b>（依赖的插件没装）：<b>不算环</b>——它由既有的
 * 「依赖未满足 ⇒ 跳过生效」逻辑处理（见 {@link PluginRegistry#missingDependencies}），
 * 插件本身仍会被装载（只是不生效），保持既有行为不变。</p>
 *
 * @author aspinacher
 * @since 2026-11-09
 */
final class PluginDependencyOrder {

    private static final Logger log = LoggerFactory.getLogger(PluginDependencyOrder.class);

    private PluginDependencyOrder() {
    }

    /**
     * 一个待排序的插件：**id + 它的类路径依赖**（{@code requires} ∪ {@code imports}）。
     *
     * @param id 插件 id
     * @param deps 类路径依赖的插件 id
     */
    record Node(String id, List<String> deps) {
    }

    /**
     * 按依赖**拓扑排序**（依赖在前）。
     *
     * @param nodes 待排序的插件
     * @return 排序后的插件（成环的插件仍会被排进去——它们**装载不了**，
     *         由 {@code PluginRuntime} 记一条错误并跳过）
     */
    static List<Node> sort(List<Node> nodes) {
        Map<String, Node> byId = new LinkedHashMap<>();
        for (Node node : nodes) {
            byId.put(node.id(), node);
        }
        List<Node> result = new ArrayList<>();
        Set<String> done = new LinkedHashSet<>();
        Set<String> visiting = new LinkedHashSet<>();
        for (Node node : nodes) {
            visit(node, byId, done, visiting, result);
        }
        return result;
    }

    /** 拓扑排序的递归体（带环检测）。 */
    private static void visit(Node node, Map<String, Node> byId, Set<String> done,
                              Set<String> visiting, List<Node> result) {
        String id = node.id();
        if (done.contains(id)) {
            return;
        }
        if (!visiting.add(id)) {
            // **成环**：点名环上的插件，明确报错——不是静默丢、也不是死循环
            log.error("插件依赖成环，以下插件装载不了（请检查清单的 requires / imports）：{}", visiting);
            visiting.remove(id);
            return;
        }
        for (String dependency : node.deps()) {
            Node target = byId.get(dependency);
            // 依赖不存在 ⇒ 不算环（由「依赖未满足 ⇒ 跳过生效」处理）
            if (target != null && !target.id().equals(id)) {
                visit(target, byId, done, visiting, result);
            }
        }
        visiting.remove(id);
        done.add(id);
        result.add(node);
    }
}
