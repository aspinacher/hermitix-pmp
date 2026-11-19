package com.bb_docs.hermitix.mock.server.tools;

import com.bb_docs.hermitix.mock.server.base.Json;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 参数化数据集（脚本 {@code request.tools.params.*(...)} 的返回值）：
 * 「同一交易跑 N 组数据」的数据源。
 *
 * <p>取值语义（**并发安全**，脚本在业务池并发执行）：
 * <ul>
 *   <li>{@link #next()} —— **轮转**（round-robin）：并发请求各拿不同行，值由
 *       {@link AtomicInteger} 保证不重复取同一行（到末尾回卷）。批量联调首选。</li>
 *   <li>{@link #random()} —— 随机取一行。</li>
 *   <li>{@link #row(int)} / {@link #all()} —— 按序号/全量取（确定性场景）。</li>
 * </ul>
 * 所有行以 {@code Map<String,String>} 给出（值统一为字符串，避免类型推断歧义）。
 */
public final class ParamSet {

    private final List<Map<String, String>> rows;
    private final AtomicInteger cursor = new AtomicInteger(0);

    public ParamSet(List<Map<String, String>> rows) {
        this.rows = rows == null ? List.of() : rows;
    }

    /** 行数。 */
    public int size() {
        return rows.size();
    }

    /** 是否为空数据集。 */
    public boolean isEmpty() {
        return rows.isEmpty();
    }

    /** 轮转取下一行（空数据集返回空 Map，不抛异常——脚本可据此走默认分支）。 */
    public Map<String, String> next() {
        if (rows.isEmpty()) {
            return Map.of();
        }
        int i = Math.floorMod(cursor.getAndIncrement(), rows.size());
        return rows.get(i);
    }

    /** 随机取一行（空数据集返回空 Map）。 */
    public Map<String, String> random() {
        if (rows.isEmpty()) {
            return Map.of();
        }
        return rows.get(ThreadLocalRandom.current().nextInt(rows.size()));
    }

    /** 按序号取一行（从 0 计）；越界抛异常（确定性场景下越界是配置错误）。 */
    public Map<String, String> row(int index) {
        if (index < 0 || index >= rows.size()) {
            throw new IndexOutOfBoundsException("参数集行号越界: " + index + "（共 " + rows.size() + " 行）");
        }
        return rows.get(index);
    }

    /** 全量行（只读视图）。 */
    public List<Map<String, String>> all() {
        return List.copyOf(rows);
    }

    /** 把某一行序列化成 JSON（便于日志/回显）。 */
    public String rowJson(int index) {
        try {
            return Json.MAPPER.writeValueAsString(row(index));
        } catch (Exception e) {
            throw new IllegalStateException("参数行序列化失败: " + e.getMessage(), e);
        }
    }

    /** 由「表头 + 行」构造（Excel/CSV 读取共用）。 */
    static ParamSet of(List<String> headers, List<List<String>> dataRows) {
        java.util.List<Map<String, String>> out = new java.util.ArrayList<>();
        for (List<String> r : dataRows) {
            Map<String, String> m = new LinkedHashMap<>();
            for (int i = 0; i < headers.size(); i++) {
                if (headers.get(i) == null || headers.get(i).isBlank()) {
                    continue;
                }
                m.put(headers.get(i).trim(), i < r.size() ? (r.get(i) == null ? "" : r.get(i)) : "");
            }
            if (m.values().stream().allMatch(v -> v == null || v.isBlank())) {
                continue;   // 跳过整行皆空（Excel 常见尾行）
            }
            out.add(m);
        }
        return new ParamSet(out);
    }
}
