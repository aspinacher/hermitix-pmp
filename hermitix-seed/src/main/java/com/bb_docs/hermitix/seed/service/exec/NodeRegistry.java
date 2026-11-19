package com.bb_docs.hermitix.seed.service.exec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 执行节点表（见 docs/30 §7）：控制节点从这儿挑节点派发任务。
 *
 * <p>从 {@code hermitix-seed.yaml} 的 {@code nodes:} 段读入：
 *
 * <pre>
 * nodes:
 *   nodeA:
 *     url: "http://10.0.0.7:8081"
 *     capacity: 4          # 可选，并发度提示；缺省 1
 *   nodeB:
 *     url: "http://10.0.0.8:8081"
 * </pre>
 *
 * <p><b>刻意不做的事</b>：不自动发现、不探测节点是否真的活着、不做负载均衡算法栈。
 * 探活交给下面的 {@link #markFailure}/{@link #markSuccess} 记账 + 熔断，
 * 因为「节点列表」与「节点健康状况」是两个关注点，混在一起会让一次网络抖动
 * 就把节点永久踢出。
 */
public final class NodeRegistry {

    /** 连续失败这么多次就摘除该节点；恢复（一次成功）后立即加回。 */
    private static final int FAIL_THRESHOLD = 3;

    /** 一个执行节点。 */
    public record Node(String id, String url, int capacity) {
    }

    private final Map<String, Node> nodes = new LinkedHashMap<>();
    private final Map<String, Integer> strikes = new LinkedHashMap<>();
    private final Map<String, Boolean> healthy = new LinkedHashMap<>();

    public NodeRegistry(List<Node> declared) {
        for (Node n : declared == null ? List.<Node>of() : declared) {
            if (n.url() == null || n.url().isBlank()) {
                throw new IllegalArgumentException("执行节点 " + n.id() + " 缺少 url");
            }
            if (n.capacity() < 1) {
                throw new IllegalArgumentException("执行节点 " + n.id() + " 的 capacity 必须 ≥ 1");
            }
            nodes.put(n.id(), n);
            strikes.put(n.id(), 0);
            healthy.put(n.id(), true);
        }
    }

    /**
     * 从配置的 {@code nodes:} 段构造；段不存在或不是 Map 时返回空表（等于只用本地）。
     *
     * <p>**坏配置必须立刻报错，不能静默洗掉**。实测三种典型手误都会被默默吞掉：
     * {@code capacity: "abc"}（非数字）、{@code capacity: -5}（负数）、
     * {@code url: 8081}（数字，忘了带协议头）。吞掉的后果是用户以为配好了，
     * 真跑起来报「无法连接执行节点」，离真正的病因（配置写错）很远。
     */
    @SuppressWarnings("unchecked")
    public static NodeRegistry from(Object raw) {
        if (!(raw instanceof Map<?, ?> map)) {
            return new NodeRegistry(List.of());
        }
        List<Node> declared = new ArrayList<>();
        for (Map.Entry<?, ?> e : map.entrySet()) {
            String id = String.valueOf(e.getKey());
            String url;
            int capacity = 1;
            if (e.getValue() instanceof Map<?, ?> conf) {
                url = requireNodeText(conf.get("url"), id, "url");
                Object cap = conf.get("capacity");
                if (cap != null) {
                    capacity = requireCapacity(cap, id);
                }
            } else {
                // 简写：nodes: {nodeA: "http://..."}
                url = requireNodeText(e.getValue(), id, "url");
            }
            declared.add(new Node(id, url, capacity));
        }
        return new NodeRegistry(declared);
    }

    /** 取值并确认为非空字符串；给调用方可读的「哪个节点哪个字段」上下文。 */
    private static String requireNodeText(Object v, String id, String field) {
        if (v == null) {
            throw new IllegalArgumentException("执行节点 " + id + " 缺少 " + field
                    + "（hermitix-seed.yaml 的 nodes: 段）");
        }
        String s = String.valueOf(v).trim();
        if (s.isEmpty()) {
            throw new IllegalArgumentException("执行节点 " + id + " 的 " + field + " 为空");
        }
        if (field.equals("url") && !s.regionMatches(true, 0, "http://", 0, 7)
                && !s.regionMatches(true, 0, "https://", 0, 8)) {
            // 手滑写成 url: 8081 或 url: 10.0.0.7 时，load 阶段毫无异常，
            // 要到派发才报「无法连接」——病因（缺协议头）和现象离得太远。
            throw new IllegalArgumentException("执行节点 " + id + " 的 url 缺少协议前缀：" + s
                    + "（应形如 http://10.0.0.7:8081）");
        }
        return s;
    }

    /** capacity 必须是正整数；非数字、负数、零都直接报错，不偷偷取默认值。 */
    private static int requireCapacity(Object v, String id) {
        int n;
        if (v instanceof Number num) {
            n = num.intValue();
        } else {
            try {
                n = Integer.parseInt(String.valueOf(v).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("执行节点 " + id + " 的 capacity 不是整数："
                        + v + "（hermitix-seed.yaml 的 nodes: 段）");
            }
        }
        if (n < 1) {
            throw new IllegalArgumentException("执行节点 " + id + " 的 capacity 必须 ≥ 1，实际 " + n);
        }
        return n;
    }

    /** 全部已声明节点（含已被摘除的——用于 {@code node list} 展示状态）。 */
    public List<Node> all() {
        return List.copyOf(nodes.values());
    }

    /** 当前**可用**的节点：未被摘除的。空表表示只能用本地执行。 */
    public List<Node> available() {
        List<Node> out = new ArrayList<>();
        for (Node n : nodes.values()) {
            if (healthy.get(n.id())) {
                out.add(n);
            }
        }
        return out;
    }

    public boolean isEmpty() {
        return nodes.isEmpty();
    }

    public Node find(String id) {
        return nodes.get(id);
    }

    /**
     * 取下一个可用节点（轮询）。空表时返回 {@code null}——调用方应退回本地执行
     * 或明确告知「没有可用节点」，由上层决定，注册表不擅自改语义。
     */
    public synchronized Node next() {
        List<Node> usable = available();
        if (usable.isEmpty()) {
            return null;
        }
        // 按**配置里的书写顺序**轮转（nodes 用 LinkedHashMap，保序）。
        // 这样顺序完全由 nodes: 节的写法决定，同批任务的分配可预测；
        // 不会出现"换台机器顺序就变了"的抖动，也就不会把同批任务挤到一台。
        int start = Math.floorMod(cursor, usable.size());
        Node picked = usable.get(start);
        cursor++;
        return picked;
    }

    private int cursor;

    /** 任务失败记账：连续 {@value #FAIL_THRESHOLD} 次摘除该节点。 */
    public synchronized void markFailure(String id) {
        Integer now = strikes.get(id);
        if (now == null) {
            return;
        }
        int next = now + 1;
        strikes.put(id, next);
        if (next >= FAIL_THRESHOLD) {
            healthy.put(id, false);
        }
    }

    /** 任务成功：清零失败计数，并把节点加回（一次成功即恢复）。 */
    public synchronized void markSuccess(String id) {
        if (strikes.containsKey(id)) {
            strikes.put(id, 0);
            healthy.put(id, true);
        }
    }

    public synchronized boolean healthy(String id) {
        return Boolean.TRUE.equals(healthy.get(id));
    }

    public synchronized int strikes(String id) {
        return strikes.getOrDefault(id, 0);
    }

    /** 为某个 id 造执行器；节点不存在时报错并列出可用 id。 */
    public HttpExecutor executorFor(String id) {
        Node node = nodes.get(id);
        if (node == null) {
            throw new IllegalArgumentException("配置中没有执行节点 " + id
                    + "（已有：" + (nodes.isEmpty() ? "无" : String.join("、", nodes.keySet())) + "）");
        }
        if (!healthy(node.id())) {
            throw new IllegalArgumentException("执行节点 " + id + " 已被摘除（连续失败 "
                    + strikes(id) + " 次）；成功一次即自动恢复，或从 nodes: 里去掉它");
        }
        return new HttpExecutor(node.url());
    }
}
