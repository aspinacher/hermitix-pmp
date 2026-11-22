package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 验收单流程（LC-09，设计册 10）：验收单 CRUD + 验收项清单批量落库与逐项结论，一个 handler 分派。
 *
 * <p>路由（module.json）：GET/POST .../acceptances（列表/新建，新建一律 PENDING，items 非空一并批量落项）；
 * GET/PUT .../acceptances/{id}（详情带 items 数组与 passRate/只改结论与签字位）；POST .../acceptances/{id}/items（追加验收项）；
 * PUT .../acceptances/items/{iid}（逐项结论/备注/转缺陷引用）；GET .../acceptances/{id}/items（项列表）。</p>
 *
 * <p>口径（设计册 §三/§六）：结论 PENDING|PASSED|CONDITIONAL|FAILED，出生一律 PENDING，流转只走 PUT；
 * 存在 ❌（FAIL）项时结论必未通过——PASSED/CONDITIONAL 一律 1001 拒绝，「有未过项还说验收通过」的验收单不放行；
 * 🟡 有条件通过必填 mustFixNote（整改期限/条件说明，回执原样带回）；❌ 项「转缺陷」本阶段只落 defect_ref
 * （defect 域软依赖，登记本身由缺陷域承载，不做跨域调用）。</p>
 */
public class AcceptanceHandler implements ApiHandler {

    /** 验收单结论四态：PENDING=待验收 */
    private static final Set<String> CONCLUSIONS = Set.of("PENDING", "PASSED", "CONDITIONAL", "FAILED");

    /** 验收项结论四态：PENDING=未确认 PASS=✅ CONDITIONAL=🟡 FAIL=❌ */
    private static final Set<String> RESULTS = Set.of("PENDING", "PASS", "CONDITIONAL", "FAIL");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String path = ctx.request.path == null ? "" : ctx.request.path;
        String iidRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("iid");
        if (iidRaw != null && !iidRaw.isBlank()) {
            // .../acceptances/items/{iid}：iid 路由形状先于 {id} 判定，"items" 不会被误当验收单 id
            if (!"PUT".equals(method)) {
                return ctx.error(1001, "不支持的方法 " + method);
            }
            return updateItem(ctx, projectId, Long.parseLong(iidRaw), body(ctx));
        }
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        if (idRaw == null || idRaw.isBlank()) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("acceptance.list"), Arrays.asList(projectId)));
            }
            if ("POST".equals(method)) {
                return create(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> acceptance = ctx.db.one(ctx.sql("acceptance.get"), Arrays.asList(id, projectId));
        if (acceptance == null) {
            return ctx.error(1004, "验收单不存在");
        }
        if (path.endsWith("/items")) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("acceptItem.list"),
                        Arrays.asList(((Number) acceptance.get("id")).longValue())));
            }
            if ("POST".equals(method)) {
                return appendItems(ctx, ((Number) acceptance.get("id")).longValue(), body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        if ("GET".equals(method)) {
            return ctx.ok(withItems(ctx, acceptance));
        }
        if ("PUT".equals(method)) {
            return updateConclusion(ctx, projectId, acceptance, body(ctx));
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    /**
     * 新建验收单：title 必填；conclusion 不收参，出生一律 PENDING（与 charter/release 同口径，流转只走 PUT）。
     * body.items 非空时一并批量落项：先整单校验（deliverable 必填、result 枚举）再逐条插入，校验不动库。
     */
    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String title = text(body.get("title"));
        if (title == null || title.isBlank()) {
            return ctx.error(1001, "缺少 title（验收单标题）");
        }
        List<?> items = itemsOf(body);
        Object invalid = validateItems(ctx, items);
        if (invalid != null) {
            return invalid;
        }
        String now = ctx.now();
        long id = ctx.db.insert(ctx.sql("acceptance.insert"), Arrays.asList(
                projectId, title,
                text(body.get("basisRef")), text(body.get("acceptDate")),
                text(body.get("customerSigner")), text(body.get("customerSignAt")),
                operator(ctx), now));
        insertItems(ctx, id, items);
        return ctx.ok(withItems(ctx, ctx.db.one(ctx.sql("acceptance.get"), Arrays.asList(id, projectId))));
    }

    /**
     * 结论流转：只改 conclusion 与客户签字位（签字位不传保持原值）。
     * 设计册 §三边界：存在 ❌（FAIL）项时结论必未通过——PASSED/CONDITIONAL 一律 1001 拒绝，
     * 未过项数写进 message；🟡 有条件通过必填 mustFixNote（整改期限/条件说明），回执原样带回。
     */
    private Object updateConclusion(ScriptContext ctx, long projectId, Map<String, Object> acceptance,
                                    Map<String, Object> body) {
        String next = upper(body.get("conclusion"));
        if (next == null || next.isBlank()) {
            return ctx.error(1001, "缺少 conclusion（PENDING→PASSED|CONDITIONAL|FAILED）");
        }
        if (!CONCLUSIONS.contains(next)) {
            return ctx.error(1001, "conclusion 须为 PENDING|PASSED|CONDITIONAL|FAILED");
        }
        long id = ((Number) acceptance.get("id")).longValue();
        if ("PASSED".equals(next) || "CONDITIONAL".equals(next)) {
            Map<String, Object> fail = ctx.db.one(ctx.sql("acceptItem.countFail"), Arrays.asList(id));
            long failCount = fail == null ? 0 : ((Number) fail.get("fail")).longValue();
            if (failCount > 0) {
                return ctx.error(1001, "存在 " + failCount + " 项 ❌ 未通过——有未过项的验收单不能结论 " + next
                        + "（设计册 §三：有 ❌ 结论必未通过），先整改重验或改结论 FAILED");
            }
        }
        String mustFixNote = text(body.get("mustFixNote"));
        if ("CONDITIONAL".equals(next) && (mustFixNote == null || mustFixNote.isBlank())) {
            return ctx.error(1001, "有条件通过（CONDITIONAL）必须填写 mustFixNote（整改期限/条件说明）");
        }
        Object signer = body.containsKey("customerSigner")
                ? text(body.get("customerSigner")) : acceptance.get("customerSigner");
        Object signAt = body.containsKey("customerSignAt")
                ? text(body.get("customerSignAt")) : acceptance.get("customerSignAt");
        ctx.db.execute(ctx.sql("acceptance.update"), Arrays.asList(next, signer, signAt, id, projectId));
        Map<String, Object> updated = withItems(ctx,
                ctx.db.one(ctx.sql("acceptance.get"), Arrays.asList(id, projectId)));
        if ("CONDITIONAL".equals(next)) {
            updated.put("mustFixNote", mustFixNote);
        }
        return ctx.ok(updated);
    }

    /**
     * 追加验收项（先整单校验再逐条插入，校验不过不动已有清单）。
     * deliverable 必填；result 枚举 PENDING|PASS|CONDITIONAL|FAIL，缺省 PENDING。
     */
    private Object appendItems(ScriptContext ctx, long acceptanceId, Map<String, Object> body) {
        List<?> items = itemsOf(body);
        if (items.isEmpty()) {
            return ctx.error(1001, "缺少 items（验收项数组 deliverable/result/note/defectRef）");
        }
        Object invalid = validateItems(ctx, items);
        if (invalid != null) {
            return invalid;
        }
        insertItems(ctx, acceptanceId, items);
        return ctx.ok(ctx.db.list(ctx.sql("acceptItem.list"), Arrays.asList(acceptanceId)));
    }

    /**
     * 逐项结论：result 枚举（缺省保持原值）；note/defect_ref 不传保持原值。
     * ❌ 项「转缺陷」本阶段只透传落 defect_ref（body.defectRef），登记本身由缺陷域承载，不做跨域调用。
     * 归属校验：验收项必须挂在本项目的验收单下，跨项目的 iid 一律「不存在」。
     */
    private Object updateItem(ScriptContext ctx, long projectId, long iid, Map<String, Object> body) {
        Map<String, Object> item = ctx.db.one(ctx.sql("acceptItem.get"), Arrays.asList(iid));
        if (item == null) {
            return ctx.error(1004, "验收项不存在");
        }
        long acceptanceId = ((Number) item.get("acceptanceId")).longValue();
        if (ctx.db.one(ctx.sql("acceptance.get"), Arrays.asList(acceptanceId, projectId)) == null) {
            return ctx.error(1004, "验收项不存在");
        }
        String result = body.get("result") == null ? text(item.get("result")) : upper(body.get("result"));
        if (!RESULTS.contains(result)) {
            return ctx.error(1001, "result 须为 PENDING|PASS|CONDITIONAL|FAIL");
        }
        String note = body.containsKey("note") ? text(body.get("note")) : text(item.get("note"));
        String defectRef = body.containsKey("defectRef")
                ? text(body.get("defectRef")) : text(item.get("defectRef"));
        ctx.db.execute(ctx.sql("acceptItem.update"), Arrays.asList(result, note, defectRef, iid, acceptanceId));
        return ctx.ok(ctx.db.one(ctx.sql("acceptItem.get"), Arrays.asList(iid)));
    }

    /** 整单校验 items（deliverable 必填、result 枚举）；返回 null=通过，否则 ctx.error 信封（校验不动库）。 */
    private Object validateItems(ScriptContext ctx, List<?> items) {
        int index = 0;
        for (Object item : items) {
            if (!(item instanceof Map)) {
                return ctx.error(1001, "items 须为对象数组（deliverable/result/note/defectRef）");
            }
            Map<?, ?> one = (Map<?, ?>) item;
            String deliverable = text(one.get("deliverable"));
            if (deliverable == null || deliverable.isBlank()) {
                return ctx.error(1001, "验收项 deliverable 不能为空（第 " + (index + 1) + " 项）");
            }
            String result = one.get("result") == null ? "PENDING" : upper(one.get("result"));
            if (!RESULTS.contains(result)) {
                return ctx.error(1001, "result 须为 PENDING|PASS|CONDITIONAL|FAIL（第 " + (index + 1) + " 项）");
            }
            index++;
        }
        return null;
    }

    private static void insertItems(ScriptContext ctx, long acceptanceId, List<?> items) {
        for (Object item : items) {
            Map<?, ?> one = (Map<?, ?>) item;
            String result = one.get("result") == null ? "PENDING" : upper(one.get("result"));
            ctx.db.insert(ctx.sql("acceptItem.insert"), Arrays.asList(
                    acceptanceId, text(one.get("deliverable")), result,
                    text(one.get("note")), text(one.get("defectRef"))));
        }
    }

    /**
     * 详情响应带上 items 数组与 passRate（✅ 数 / 非 PENDING 数，2 位小数；
     * 全 PENDING 或无项时为 null——「还没有可汇总的结论」与「0%」不是一回事）。
     */
    private static Map<String, Object> withItems(ScriptContext ctx, Map<String, Object> acceptance) {
        long id = ((Number) acceptance.get("id")).longValue();
        List<Map<String, Object>> items = ctx.db.list(ctx.sql("acceptItem.list"), Arrays.asList(id));
        Map<String, Object> out = new LinkedHashMap<>(acceptance);
        out.put("items", items);
        long confirmed = 0;
        long passed = 0;
        for (Map<String, Object> item : items) {
            String result = String.valueOf(item.get("result"));
            if (!"PENDING".equals(result)) {
                confirmed++;
            }
            if ("PASS".equals(result)) {
                passed++;
            }
        }
        out.put("passRate", confirmed == 0 ? null
                : BigDecimal.valueOf(passed).divide(BigDecimal.valueOf(confirmed), 2, RoundingMode.HALF_UP));
        return out;
    }

    private static List<?> itemsOf(Map<String, Object> body) {
        Object raw = body.get("items");
        return raw instanceof List ? (List<?>) raw : List.of();
    }

    private static String operator(ScriptContext ctx) {
        return ctx.user == null ? null : String.valueOf(ctx.user.get("username"));
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private static String upper(Object v) {
        return v == null ? null : String.valueOf(v).trim().toUpperCase(Locale.ROOT);
    }

    private static Map<String, Object> body(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        return body == null ? Map.of() : body;
    }
}
