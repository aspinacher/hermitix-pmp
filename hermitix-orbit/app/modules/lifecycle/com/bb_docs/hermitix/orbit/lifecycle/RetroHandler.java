package com.bb_docs.hermitix.orbit.lifecycle;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 复盘报告（LC-10，设计册 11）：复盘 CRUD + 三栏条目 + 素材挂接，一个 handler 分派全部 6 条路由。
 *
 * <p>路由（module.json）：GET/POST .../retros（列表/新建，新建自动生成 data_snapshot 聚合快照）；
 * GET/PUT .../retros/{id}（详情 retro+items+refs / 编辑与条目整体覆盖）；
 * POST .../retros/{id}/items（单条追加）；POST .../retros/{id}/refs（挂事件/风险/变更素材）。</p>
 *
 * <p>口径（设计册 §六）：快照为登记时点数据，不随后续变更刷新——聚合读 defect（delivery 域，
 * 跨域只读 count）/lc_event/lc_risk/lc_timesheet，聚合查询失败（如旧库缺表）时字段回 null
 * （「无数据」语义，复盘登记不因此失败），风险关闭率零风险时为 null（除零不产数）。
 * 条目 kind ∈ GOOD|IMPROVE|ACTION：ACTION 必填 owner，owner/dueDate 仅行动项有义（其余条目强制 null）。
 * retroItem.update / retroRef.delete / retroRef.deleteAll 三键本期无路由先就位（口径同 duty.delete）。</p>
 */
public class RetroHandler implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    /** 条目三类：做得好 / 待改进 / 行动项 */
    private static final Set<String> KINDS = Set.of("GOOD", "IMPROVE", "ACTION");

    /** 行动项状态两态 */
    private static final Set<String> STATUSES = Set.of("OPEN", "DONE");

    /** 素材三类：事件 / 风险 / 变更 */
    private static final Set<String> REF_TYPES = Set.of("EVENT", "RISK", "CHANGE");

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String idRaw = ctx.request.pathVars == null ? null : ctx.request.pathVar("id");
        if (idRaw == null || idRaw.isBlank()) {
            if ("GET".equals(method)) {
                return ctx.ok(ctx.db.list(ctx.sql("retro.list"), Arrays.asList(projectId)));
            }
            if ("POST".equals(method)) {
                return create(ctx, projectId, body(ctx));
            }
            return ctx.error(1001, "不支持的方法 " + method);
        }
        long id = Long.parseLong(idRaw);
        Map<String, Object> retro = ctx.db.one(ctx.sql("retro.get"), Arrays.asList(id, projectId));
        if (retro == null) {
            return ctx.error(1004, "复盘不存在");
        }
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if (path.endsWith("/items")) {
            if (!"POST".equals(method)) {
                return ctx.error(1001, "不支持的方法 " + method);
            }
            return appendItem(ctx, ((Number) retro.get("id")).longValue(), body(ctx));
        }
        if (path.endsWith("/refs")) {
            if (!"POST".equals(method)) {
                return ctx.error(1001, "不支持的方法 " + method);
            }
            return addRef(ctx, ((Number) retro.get("id")).longValue(), body(ctx));
        }
        if ("GET".equals(method)) {
            return ctx.ok(withItemsAndRefs(ctx, retro));
        }
        if ("PUT".equals(method)) {
            return update(ctx, projectId, retro, body(ctx));
        }
        return ctx.error(1001, "不支持的方法 " + method);
    }

    /**
     * 新建复盘：title 必填；data_snapshot 登记时点自动聚合（不收参，见 {@link #snapshot}），
     * creator 记当前用户名（匿名则空）。
     */
    private Object create(ScriptContext ctx, long projectId, Map<String, Object> body) {
        String title = text(body.get("title"));
        if (title == null || title.isBlank()) {
            return ctx.error(1001, "缺少 title（复盘标题）");
        }
        long id = ctx.db.insert(ctx.sql("retro.insert"), Arrays.asList(
                projectId, title, clipDate(body.get("heldDate")),
                snapshotJson(snapshot(ctx, projectId)),
                ctx.user == null ? null : String.valueOf(ctx.user.get("username")),
                ctx.now()));
        return ctx.ok(withItemsAndRefs(ctx, ctx.db.one(ctx.sql("retro.get"), Arrays.asList(id, projectId))));
    }

    /**
     * 编辑：title/heldDate 在位即改（retro.update 两列一起落，未给的沿用原值）；
     * body.items 在位即整体覆盖（先整体校验再 deleteAll + 逐条插，校验不过不动已有条目）。
     */
    private Object update(ScriptContext ctx, long projectId, Map<String, Object> retro, Map<String, Object> body) {
        long id = ((Number) retro.get("id")).longValue();
        boolean hasTitle = body.containsKey("title");
        boolean hasHeldDate = body.containsKey("heldDate");
        boolean hasItems = body.containsKey("items");
        if (!hasTitle && !hasHeldDate && !hasItems) {
            return ctx.error(1001, "缺少更新内容（title/heldDate/items 任一）");
        }
        if (hasTitle || hasHeldDate) {
            String newTitle = hasTitle ? text(body.get("title")) : text(retro.get("title"));
            if (newTitle == null || newTitle.isBlank()) {
                return ctx.error(1001, "title 不能为空");
            }
            String newHeldDate = hasHeldDate ? clipDate(body.get("heldDate")) : text(retro.get("heldDate"));
            ctx.db.execute(ctx.sql("retro.update"), Arrays.asList(newTitle, newHeldDate, id, projectId));
        }
        if (hasItems) {
            Object replaced = replaceItems(ctx, id, itemsOf(body));
            if (replaced != null) {
                return replaced;
            }
        }
        return ctx.ok(withItemsAndRefs(ctx, ctx.db.one(ctx.sql("retro.get"), Arrays.asList(id, projectId))));
    }

    /**
     * 条目整体覆盖：先整体校验再 deleteAll + 逐条插——校验不过不动已有条目（口径同发布检查单）。
     * 校验失败返回 1001 错误信封；成功返回 null（响应由调用方组装）。
     */
    private Object replaceItems(ScriptContext ctx, long retroId, List<?> items) {
        List<List<Object>> rows = new ArrayList<>();
        int index = 0;
        for (Object item : items) {
            String err = itemError(item, index);
            if (err != null) {
                return ctx.error(1001, err);
            }
            rows.add(itemRow((Map<?, ?>) item, retroId));
            index++;
        }
        ctx.db.execute(ctx.sql("retroItem.deleteAll"), Arrays.asList(retroId));
        for (List<Object> row : rows) {
            ctx.db.insert(ctx.sql("retroItem.insert"), row);
        }
        return null;
    }

    /** 单条追加：同款校验（kind 枚举 / text 必填 / ACTION 必填 owner），插完回当前全部条目。 */
    private Object appendItem(ScriptContext ctx, long retroId, Map<String, Object> body) {
        String err = itemError(body, -1);
        if (err != null) {
            return ctx.error(1001, err);
        }
        ctx.db.insert(ctx.sql("retroItem.insert"), itemRow(body, retroId));
        return ctx.ok(ctx.db.list(ctx.sql("retroItem.list"), Arrays.asList(retroId)));
    }

    /** 挂素材：refType ∈ EVENT|RISK|CHANGE、refId 数字；(retro_id, ref_type, ref_id) 唯一，重复回 1001。 */
    private Object addRef(ScriptContext ctx, long retroId, Map<String, Object> body) {
        String refType = upper(body.get("refType"));
        if (!REF_TYPES.contains(refType)) {
            return ctx.error(1001, "refType 须为 EVENT|RISK|CHANGE");
        }
        Object rawId = body.get("refId");
        if (!(rawId instanceof Number)) {
            return ctx.error(1001, "缺少 refId（数字）");
        }
        long refId = ((Number) rawId).longValue();
        for (Map<String, Object> ref : ctx.db.list(ctx.sql("retroRef.list"), Arrays.asList(retroId))) {
            if (refType.equals(String.valueOf(ref.get("refType")))
                    && refId == ((Number) ref.get("refId")).longValue()) {
                return ctx.error(1001, "该素材已挂接（" + refType + " #" + refId + "）");
            }
        }
        ctx.db.insert(ctx.sql("retroRef.insert"), Arrays.asList(retroId, refType, refId));
        return ctx.ok(ctx.db.list(ctx.sql("retroRef.list"), Arrays.asList(retroId)));
    }

    /** 详情/变更响应带 items（GOOD→IMPROVE→ACTION 分组序）与 refs 数组。 */
    private Object withItemsAndRefs(ScriptContext ctx, Map<String, Object> retro) {
        long id = ((Number) retro.get("id")).longValue();
        Map<String, Object> out = new LinkedHashMap<>(retro);
        out.put("items", ctx.db.list(ctx.sql("retroItem.list"), Arrays.asList(id)));
        out.put("refs", ctx.db.list(ctx.sql("retroRef.list"), Arrays.asList(id)));
        return out;
    }

    /**
     * 登记时点聚合快照（retro.snapshotAgg 四计数子查询）：defect 总数 / 事件总数 / 风险关闭率 /
     * 工时合计。聚合查询整体失败（如旧库缺 defect 表）时四个字段回 null——「无数据」语义，
     * 复盘登记不因此失败；风险关闭率在零风险时由 SQL 返 null（除零不产数）。
     */
    private Map<String, Object> snapshot(ScriptContext ctx, long projectId) {
        Map<String, Object> agg;
        try {
            agg = ctx.db.one(ctx.sql("retro.snapshotAgg"),
                    Arrays.asList(projectId, projectId, projectId, projectId));
        } catch (RuntimeException ex) {
            agg = null;
        }
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("defectTotal", agg == null ? null : agg.get("defectTotal"));
        snap.put("eventTotal", agg == null ? null : agg.get("eventTotal"));
        snap.put("riskCloseRate", agg == null ? null : agg.get("riskCloseRate"));
        snap.put("hoursTotal", agg == null ? null : agg.get("hoursTotal"));
        return snap;
    }

    /** 快照落 text 列前的 JSON 串；序列化失败（理论不可达）时回 null，不挡登记。 */
    private static String snapshotJson(Map<String, Object> snapshot) {
        try {
            return JSON.writeValueAsString(snapshot);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /**
     * 条目校验：不合法返回错误消息，合法返回 null（index < 0 时不带序号前缀，单条追加场景）。
     * kind ∈ GOOD|IMPROVE|ACTION；text 必填；ACTION 必填 owner；status 给了须为 OPEN|DONE。
     */
    private static String itemError(Object item, int index) {
        String at = index < 0 ? "" : "第 " + (index + 1) + " 条条目：";
        if (!(item instanceof Map)) {
            return "items 须为对象数组（kind/text/owner/dueDate）";
        }
        Map<?, ?> one = (Map<?, ?>) item;
        String kind = upper(one.get("kind"));
        if (!KINDS.contains(kind)) {
            return at + "kind 须为 GOOD|IMPROVE|ACTION";
        }
        String content = text(one.get("text"));
        if (content == null || content.isBlank()) {
            return at + "text 不能为空";
        }
        if ("ACTION".equals(kind)) {
            String owner = text(one.get("owner"));
            if (owner == null || owner.isBlank()) {
                return at + "行动项缺 owner（责任人）";
            }
        }
        String status = upper(one.get("status"));
        if (status != null && !status.isBlank() && !STATUSES.contains(status)) {
            return at + "status 须为 OPEN|DONE";
        }
        return null;
    }

    /**
     * 插入参数 [retroId, kind, text, owner, dueDate, status]——**须先过 {@link #itemError}**。
     * owner/dueDate 仅行动项有义（设计册 §四：行动项带责任人与期限），其余条目强制 null；
     * status 缺省 OPEN。
     */
    private static List<Object> itemRow(Map<?, ?> item, long retroId) {
        String kind = upper(item.get("kind"));
        boolean action = "ACTION".equals(kind);
        String status = upper(item.get("status"));
        return Arrays.asList(
                retroId,
                kind,
                text(item.get("text")),
                action ? text(item.get("owner")) : null,
                action ? clipDate(item.get("dueDate")) : null,
                status == null || status.isBlank() ? "OPEN" : status);
    }

    private static List<?> itemsOf(Map<String, Object> body) {
        Object raw = body.get("items");
        return raw instanceof List ? (List<?>) raw : List.of();
    }

    /** varchar(16) 日期列口径（同 DutyHandler）：trim 后截断到 16 字符；空白归 null。 */
    private static String clipDate(Object v) {
        if (v == null) {
            return null;
        }
        String s = String.valueOf(v).trim();
        return s.isEmpty() ? null : s.substring(0, Math.min(s.length(), 16));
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
