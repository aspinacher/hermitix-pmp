package com.bb_docs.hermitix.orbit.dataset;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **测试数据集**（S-220 MVP，16 册 §一）：数据集 CRUD（登记 + 元信息）。
 * 数据行在 FileStore（CSV），库里只有登记与元信息；导入走 {@link DatasetImport}，
 * 下载走 {@link DatasetContent}。取值策略（take_strategy）落表，消费方按它喂参。
 * 作用域 = 项目 × 工作类型（16 册 §七 评审对齐交付）。
 *
 * <p><b>领用 / 归还</b>（16 册 §七 P1-3 / P1-4，2026-11-13）：POST …/{id}/claim（rows=N +
 * 可选 match）**原子标记 N 行 consumed 并返回行内容**；POST …/{id}/release（rows / all +
 * dirty）归还。并发安全＝**CAS 循环**（state_rev 乐观版本，对不上重试，最多 6 次）；
 * 选行由 {@link DatasetStrategy} 纯函数按策略挑；行级状态在 index_json（{@link DatasetStates}）。</p>
 */
public class DatasetHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        boolean hasId = ctx.request.pathVars != null && ctx.request.pathVars.get("id") != null;
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if (path.endsWith("/claim")) {
            return claim(ctx, projectId, workType);
        }
        if (path.endsWith("/release")) {
            return release(ctx, projectId, workType);
        }
        if ("GET".equals(method)) {
            if (!hasId) {
                return ctx.ok(ctx.db.list(ctx.sql("dataset.list"), Arrays.asList(projectId, workType)));
            }
            Map<String, Object> row = ctx.db.one(ctx.sql("dataset.get"),
                    Arrays.asList(ctx.pathId(), projectId, workType));
            if (row == null) {
                return ctx.error(1004, "数据集不存在");
            }
            return ctx.ok(row);
        }
        if ("DELETE".equals(method)) {
            long id = ctx.pathId();
            if (ctx.db.one(ctx.sql("dataset.idExists"), Arrays.asList(id, projectId, workType)) == null) {
                return ctx.error(1004, "数据集不存在");
            }
            ctx.db.execute(ctx.sql("dataset.softDelete"), Arrays.asList(ctx.now(), id));
            return ctx.ok(Map.of("deleted", true));
        }
        if ("POST".equals(method) && !hasId) {
            return create(ctx, projectId, workType);
        }
        return update(ctx, projectId, workType);
    }

    private Object create(ScriptContext ctx, long projectId, String workType) {
        String name = name(ctx.request.body());
        if (name == null) {
            return ctx.error(1001, "数据集名称不能为空");
        }
        Map<String, Object> dup = ctx.db.one(ctx.sql("dataset.existsName"), Arrays.asList(projectId, workType, name));
        if (dup != null && ((Number) dup.get("c")).intValue() > 0) {
            return ctx.error(1005, "同名数据集已存在");
        }
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("dataset.insert"),
                Arrays.asList(projectId, workType, name, description(ctx.request.body()), null, 0, null,
                        "MANUAL", 0, takeStrategy(ctx.request.body()), now, now));
        return ctx.ok(Map.of("id", id));
    }

    private Object update(ScriptContext ctx, long projectId, String workType) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("dataset.idExists"), Arrays.asList(id, projectId, workType)) == null) {
            return ctx.error(1004, "数据集不存在");
        }
        String name = name(ctx.request.body());
        if (name == null) {
            return ctx.error(1001, "数据集名称不能为空");
        }
        Map<String, Object> dup = ctx.db.one(ctx.sql("dataset.existsNameExcl"),
                Arrays.asList(projectId, workType, name, id));
        if (dup != null && ((Number) dup.get("c")).intValue() > 0) {
            return ctx.error(1005, "同名数据集已存在");
        }
        ctx.db.execute(ctx.sql("dataset.update"),
                Arrays.asList(name, description(ctx.request.body()),
                        takeStrategy(ctx.request.body()), ctx.now(), id));
        return ctx.ok(Map.of("id", id));
    }

    /**
     * **领用**（16 册 §七 P1-3）：rows=N（默认 1）原子标记 N 行 consumed 并返回行内容；
     * 可选 match（列名 → 期望值）给 BY_FIELD 过滤。CAS 循环最多 6 次：
     * 每轮读快照（states + rev）→ 选行 → 条件写回（WHERE state_rev = 读到的值）——
     * 写失败即有人抢先，重读重算。free 不足：有多少发多少并标 exhausted；全空回明确错误（不静默当空）。
     */
    private Object claim(ScriptContext ctx, long projectId, String workType) {
        long id = ctx.pathId();
        Map<String, Object> body = ctx.request.body();
        int n = body.get("rows") instanceof Number num ? num.intValue() : 1;
        if (n < 1) {
            return ctx.error(1001, "rows 至少为 1");
        }
        Object matchRaw = body.get("match");
        for (int attempt = 0; attempt < 6; attempt++) {
            Map<String, Object> row = ctx.db.one(ctx.sql("dataset.claimRead"),
                    Arrays.asList(id, projectId, workType));
            if (row == null) {
                return ctx.error(1004, "数据集不存在");
            }
            int rowCount = row.get("rowCount") instanceof Number num ? num.intValue() : 0;
            String fileKey = row.get("fileKey") == null ? null : String.valueOf(row.get("fileKey"));
            String strategy = String.valueOf(row.get("takeStrategy"));
            long rev = row.get("stateRev") instanceof Number num ? num.longValue() : 0L;
            DatasetStates states = DatasetStates.parse(row.get("indexJson") == null ? null
                    : String.valueOf(row.get("indexJson")));
            List<Integer> free = freeRows(rowCount, states);
            if (free.isEmpty()) {
                return ctx.error(1001, "数据集行已领完（可 release 归还后重领，或换数据集）");
            }
            java.util.function.Predicate<Integer> match = matchPredicate(matchRaw,
                    fileKey == null ? null : new String(ctx.files.read(fileKey), java.nio.charset.StandardCharsets.UTF_8));
            List<Integer> picked = DatasetStrategy.select(strategy, free, states.usedRows(), n, match,
                    new java.util.Random());
            if (picked.isEmpty()) {
                return ctx.error(1001, "无匹配行（BY_FIELD 条件下没有 free 行命中）");
            }
            boolean exhausted = free.size() <= picked.size();
            states.mark(picked, DatasetStates.CONSUMED);
            int updated = ctx.db.execute(ctx.sql("dataset.statesCas"),
                    Arrays.asList(states.serialize(), ctx.now(), id, rev));
            if (updated > 0) {
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.putAll(claimedPayload(ctx, fileKey, picked));
                payload.put("exhausted", exhausted);
                return ctx.ok(payload);
            }
        }
        return ctx.error(1005, "并发领用冲突（重试 6 次未成）——请重试");
    }

    /** BY_FIELD 谓词：body.match = {列名: 期望值}；行内容按 CSV 解析后比对（无 match 返回 null）。 */
    private java.util.function.Predicate<Integer> matchPredicate(Object matchRaw, String csv) {
        if (!(matchRaw instanceof Map<?, ?> match) || match.isEmpty() || csv == null) {
            return null;
        }
        DatasetCsv.Parsed parsed = DatasetCsv.parse(csv);
        return idx -> {
            List<String> rowValues = idx >= 0 && idx < parsed.rows().size() ? parsed.rows().get(idx) : List.of();
            for (Map.Entry<?, ?> e : match.entrySet()) {
                String col = String.valueOf(e.getKey()).trim();
                int ci = parsed.columns().indexOf(col);
                String actual = ci >= 0 && ci < rowValues.size() ? rowValues.get(ci) : "";
                if (!actual.equals(String.valueOf(e.getValue()))) {
                    return false;
                }
            }
            return true;
        };
    }

    /** 领用响应：行号 + 列值。CSV 读取失败不回内容但领用已生效（CAS 已提交）。 */
    private Map<String, Object> claimedPayload(ScriptContext ctx, String fileKey, List<Integer> picked) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<String> columns = List.of();
        List<List<String>> rows = List.of();
        if (fileKey != null) {
            byte[] bytes = ctx.files.read(fileKey);
            if (bytes != null) {
                DatasetCsv.Parsed parsed = DatasetCsv.parse(
                        new String(bytes, java.nio.charset.StandardCharsets.UTF_8));
                columns = parsed.columns();
                rows = parsed.rows();
            }
        }
        for (Integer idx : picked) {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("row", idx);
            if (idx < rows.size()) {
                List<String> cells = rows.get(idx);
                Map<String, String> values = new LinkedHashMap<>();
                for (int i = 0; i < columns.size() && i < cells.size(); i++) {
                    values.put(columns.get(i), cells.get(i));
                }
                one.put("values", values);
            }
            out.add(one);
        }
        return Map.of("claimed", out);
    }

    /**
     * **归还**（16 册 §七 P1-4）：rows（行号数组）或 all=true；dirty=true 标污染
     * （不再参与领用，人工恢复）。CAS 循环同 claim。
     */
    private Object release(ScriptContext ctx, long projectId, String workType) {
        long id = ctx.pathId();
        Map<String, Object> body = ctx.request.body();
        boolean dirty = Boolean.TRUE.equals(body.get("dirty"));
        boolean all = Boolean.TRUE.equals(body.get("all"));
        List<Integer> rows = new ArrayList<>();
        if (body.get("rows") instanceof List<?> list) {
            for (Object o : list) {
                if (o instanceof Number num) {
                    rows.add(num.intValue());
                }
            }
        }
        for (int attempt = 0; attempt < 6; attempt++) {
            Map<String, Object> row = ctx.db.one(ctx.sql("dataset.claimRead"),
                    Arrays.asList(id, projectId, workType));
            if (row == null) {
                return ctx.error(1004, "数据集不存在");
            }
            int rowCount = row.get("rowCount") instanceof Number num ? num.intValue() : 0;
            long rev = row.get("stateRev") instanceof Number num ? num.longValue() : 0L;
            DatasetStates states = DatasetStates.parse(row.get("indexJson") == null ? null
                    : String.valueOf(row.get("indexJson")));
            List<Integer> target = new ArrayList<>();
            if (all) {
                for (int i = 0; i < rowCount; i++) {
                    if (!DatasetStates.FREE.equals(states.stateOf(i))) {
                        target.add(i);
                    }
                }
            } else {
                for (Integer r : rows) {
                    if (r >= 0 && r < rowCount) {
                        target.add(r);
                    }
                }
            }
            if (target.isEmpty()) {
                return ctx.ok(Map.of("released", 0));
            }
            states.mark(target, dirty ? DatasetStates.DIRTY : DatasetStates.FREE);
            int updated = ctx.db.execute(ctx.sql("dataset.statesCas"),
                    Arrays.asList(states.serialize(), ctx.now(), id, rev));
            if (updated > 0) {
                return ctx.ok(Map.of("released", target.size()));
            }
        }
        return ctx.error(1005, "并发归还冲突（重试 6 次未成）——请重试");
    }

    /** free 行号（升序；consumed / dirty 不参与）。 */
    private static List<Integer> freeRows(int rowCount, DatasetStates states) {
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < rowCount; i++) {
            if (DatasetStates.FREE.equals(states.stateOf(i))) {
                free.add(i);
            }
        }
        return free;
    }

    private String name(Map<String, Object> body) {
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        return name == null || name.isEmpty() ? null : name;
    }

    private String description(Map<String, Object> body) {
        Object d = body.get("description");
        return d == null || d.toString().isBlank() ? null : d.toString();
    }

    /** 取值策略白名单（S-220 增量）；空/非法回落 SEQUENTIAL。 */
    private String takeStrategy(Map<String, Object> body) {
        String s = body.get("takeStrategy") == null ? "" : body.get("takeStrategy").toString().trim().toUpperCase();
        return List.of("SEQUENTIAL", "RANDOM", "UNIQUE", "BY_FIELD").contains(s) ? s : "SEQUENTIAL";
    }
}
