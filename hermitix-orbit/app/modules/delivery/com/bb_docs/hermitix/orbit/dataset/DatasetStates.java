package com.bb_docs.hermitix.orbit.dataset;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * **行级状态索引**（16 册 §七 P1-2）：dataset.index_json 的序列化与语义。
 *
 * <p>数据行在 FileStore（CSV），**行级状态进索引不进数据行**——JSON 只存**非 free** 的行：
 * 缺失即 free。三态：consumed（领用占用）/ dirty（归还时污染标记）/ used（曾被领用——
 * UNIQUE 去重用，归还后行回 free 但 used 保留）。</p>
 *
 * <p>JSON 形态（**自产自销**：写侧只有本类）：{"consumed":[0,3],"dirty":[5],"used":[0,2]}。
 * 解析坏 JSON 如实回落「全 free」——CAS 版本号兜并发。引号一律用字符字面量（本文件零转义）。</p>
 *
 * @author aspinacher
 * @since 2026-11-13
 */
public final class DatasetStates {

    public static final String CONSUMED = "consumed";
    public static final String DIRTY = "dirty";
    public static final String FREE = "free";

    /** JSON 的双引号（字符字面量，全文件免转义）。 */
    private static final char DQ = '"';

    private final Map<Integer, String> rowStates;
    private final Set<Integer> used;

    private DatasetStates(Map<Integer, String> rowStates, Set<Integer> used) {
        this.rowStates = rowStates;
        this.used = used;
    }

    public static DatasetStates empty() {
        return new DatasetStates(new HashMap<>(), new HashSet<>());
    }

    /** 解析 index_json；空 / 坏 JSON 如实回落「全 free」。 */
    public static DatasetStates parse(String json) {
        Map<Integer, String> rowStates = new HashMap<>();
        Set<Integer> used = new HashSet<>();
        if (json == null || json.isBlank()) {
            return new DatasetStates(rowStates, used);
        }
        for (Integer i : parseIntArray(json, CONSUMED)) {
            rowStates.put(i, CONSUMED);
        }
        for (Integer i : parseIntArray(json, DIRTY)) {
            rowStates.put(i, DIRTY);
        }
        used.addAll(parseIntArray(json, "used"));
        for (Integer i : used) {
            rowStates.putIfAbsent(i, FREE);
        }
        return new DatasetStates(rowStates, used);
    }

    private static List<Integer> parseIntArray(String json, String key) {
        List<Integer> out = new ArrayList<>();
        String needle = DQ + key + DQ + ":";
        int k = json.indexOf(needle);
        if (k < 0) {
            return out;
        }
        int open = json.indexOf('[', k);
        int close = json.indexOf(']', open);
        if (open < 0 || close < 0) {
            return out;
        }
        for (String part : json.substring(open + 1, close).split(",")) {
            String v = part.trim();
            if (!v.isEmpty()) {
                out.add(Integer.parseInt(v));
            }
        }
        return out;
    }

    /** 序列化（consumed/dirty 从状态表；used 直接来自集合——归还后仍保留，UNIQUE 去重依赖它）。 */
    public String serialize() {
        StringBuilder sb = new StringBuilder(64);
        sb.append('{');
        appendArray(sb, CONSUMED);
        sb.append(',');
        appendArray(sb, DIRTY);
        sb.append(',');
        sb.append(DQ).append("used").append(DQ).append(':').append('[');
        boolean firstUsed = true;
        for (Integer i : used) {
            if (!firstUsed) {
                sb.append(',');
            }
            sb.append(i);
            firstUsed = false;
        }
        sb.append(']');
        return sb.append('}').toString();
    }

    private void appendArray(StringBuilder sb, String state) {
        sb.append(DQ).append(state).append(DQ).append(':').append('[');
        boolean first = true;
        for (Map.Entry<Integer, String> e : rowStates.entrySet()) {
            if (state.equals(e.getValue())) {
                if (!first) {
                    sb.append(',');
                }
                sb.append(e.getKey());
                first = false;
            }
        }
        sb.append(']');
    }

    /** 行当前状态（缺条目 = free）。 */
    public String stateOf(int rowIndex) {
        return rowStates.getOrDefault(rowIndex, FREE);
    }

    /** 标一批行的状态（consumed / dirty / free；consumed 同时记入 used）。 */
    public void mark(List<Integer> rows, String state) {
        for (Integer r : rows) {
            if (FREE.equals(state)) {
                rowStates.remove(r);
            } else {
                rowStates.put(r, state);
            }
        }
        if (CONSUMED.equals(state)) {
            used.addAll(rows);
        }
    }

    /** 曾被领用过的行（UNIQUE 去重：发过的不再发，即使已归还）。 */
    public Set<Integer> usedRows() {
        return used;
    }
}
