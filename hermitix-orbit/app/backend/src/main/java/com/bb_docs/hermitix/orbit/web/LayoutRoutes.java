package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.Timestamps;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * **布局方案**的内核路由（S-58 / 09_布局配置.md §六）。
 *
 * <p>布局是**数据**：本类提供「可编排的菜单清单（catalog）」「当前生效方案（active）」
 * 与「方案 CRUD / 激活 / 复制 / 预览」几个端点；外壳（AppLayout）按 {@code active} 渲染。</p>
 *
 * <p><b>安全</b>：编排≠授权——渲染前仍按权限过滤（catalog 已按调用者权限过滤掉无权菜单，
 * 方案里引用到无权菜单的条目因此自然不出现）。平台级 / 角色级方案的维护要求平台管理员，
 * 项目级要求项目维护者，个人方案仅本人可改（09 §七）。</p>
 *
 * @author aspinacher
 * @since 2026-10-23
 */
public class LayoutRoutes {

    private static final Logger log = LoggerFactory.getLogger(LayoutRoutes.class);

    /** JSON 序列化（编排内容落库前转字符串）——项目统一用 Jackson 3。 */
    private static final tools.jackson.databind.ObjectMapper JSON = new tools.jackson.databind.ObjectMapper();

    /** 出厂默认方案的资源文件（**数据文件**，不写死在代码里——见「不硬编码」铁律）。 */
    private static final String BUILTIN_RESOURCE = "db/layout/builtin-default.json";

    /** 支持的端维度（18 册多端兼容：各端各持一份生效方案）。 */
    private static final List<String> CLIENTS = List.of("pc", "mobile", "app");

    private final LayoutStore store;
    private final PluginRegistry registry;
    private final DataAccess data;

    public LayoutRoutes(LayoutStore store, PluginRegistry registry, DataAccess data) {
        this.store = store;
        this.registry = registry;
        this.data = data;
    }

    public void register(Router router) {
        // 可编排的菜单清单：插件清单 + 内核内置，按调用者权限过滤（编排≠授权，见类注释）
        router.add("GET", "/api/v1/layout/catalog", ctx -> ctx.ok(catalog(ctx)));
        // 当前生效方案：按 USER > PROJECT > ROLE > PLATFORM 逐档回落
        router.add("GET", "/api/v1/layout/active", ctx -> ctx.ok(active(ctx)));
        // 方案 CRUD（维护类操作要求相应权限）
        router.add("GET", "/api/v1/layout/schemes", ctx -> ctx.ok(LayoutStore.summaries(store.all())));
        router.add("GET", "/api/v1/layout/schemes/{id}", ctx -> ctx.ok(scheme(ctx, ctx.pathId("id"))));
        router.add("POST", "/api/v1/layout/schemes", ctx -> ctx.ok(create(ctx)));
        router.add("PUT", "/api/v1/layout/schemes/{id}", ctx -> ctx.ok(update(ctx, ctx.pathId("id"))));
        router.add("DELETE", "/api/v1/layout/schemes/{id}", ctx -> ctx.ok(remove(ctx, ctx.pathId("id"))));
        // 设为默认（某作用域的默认档）
        router.add("POST", "/api/v1/layout/schemes/{id}/activate", ctx -> ctx.ok(activate(ctx, ctx.pathId("id"))));
        // 复制（改出厂预置前先复制一份）
        router.add("POST", "/api/v1/layout/schemes/{id}/duplicate", ctx -> ctx.ok(duplicate(ctx, ctx.pathId("id"))));
    }

    /**
     * 可编排的菜单清单（catalog）：**平台真有的入口**——插件清单贡献的菜单 + 插件提供的前端页面
     * + 宿主内置入口。
     *
     * <p>设计器里「能拖进画布的，都是平台上真存在的入口」（09 §一）——清单不含任何杜撰项。</p>
     *
     * <p><b>为什么还要并入前端页面</b>：有些页**不由菜单下发**（看板 / 会议 / 日程 / 知识 / 汇报 /
     * 分析——它们只在插件的 {@code frontend.routes} 里声明，菜单树里没有）。
     * 若 catalog 只收菜单，这些页就无法被编排进布局——左栏会缺项。</p>
     */
    private List<Map<String, Object>> catalog(ScriptContext ctx) {
        List<Map<String, Object>> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        // 插件贡献的菜单（**已按调用者权限过滤**——编排≠授权，无权菜单不进清单）
        List<Map<String, Object>> menus = registry.menusFor(ctx.user);
        // 纯分组菜单（自身无落点、子项才是页，如运维中心 `ops`）的目标路径：
        // 取它**第一个有 path 的子菜单**——子项在清单里是 `parent` 关联的平级项，故按 parent 找。
        Map<String, String> childPathByParent = new LinkedHashMap<>();
        for (Map<String, Object> menu : menus) {
            Object parent = menu.get("parent");
            Object path = menu.get("path");
            if (parent != null && path != null && !path.toString().isEmpty()) {
                childPathByParent.putIfAbsent(parent.toString(), path.toString());
            }
        }
        for (Map<String, Object> menu : menus) {
            Object key = menu.get("key");
            if (key == null || !seen.add(key.toString())) {
                continue;
            }
            Map<String, Object> entry = item(menu);
            if (entry.get("path") == null && key != null) {
                entry.put("path", childPathByParent.get(key.toString()));
            }
            result.add(entry);
        }
        // 插件提供的前端页面（菜单树里没有的那些：看板 / 会议 / 日程 / 知识 / 汇报 / 分析…）
        for (Map<String, Object> plugin : registry.frontendsFor(ctx.user)) {
            Object routes = plugin.get("routes");
            if (!(routes instanceof List)) {
                continue;
            }
            for (Object entry : (List<?>) routes) {
                if (!(entry instanceof Map)) {
                    continue;
                }
                Map<?, ?> route = (Map<?, ?>) entry;
                Object key = route.get("key");
                Object path = route.get("path");
                if (key == null || path == null || !seen.add(key.toString())) {
                    continue;
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("key", key.toString());
                item.put("label", route.get("title") != null ? route.get("title") : key.toString());
                item.put("path", path.toString());
                item.put("permission", route.get("permission"));
                // 图标也要带出来（S-89）：看板 / 会议 / 日程 / 知识 / 汇报 / 分析这些页**只由
                // frontend.routes 声明、没有菜单项**——不带图标则左栏与设计器里这几项全是「光头」
                if (route.get("icon") != null) {
                    item.put("icon", route.get("icon"));
                }
                if (route.get("workTypes") instanceof List<?> types && !types.isEmpty()) {
                    item.put("workTypes", types);
                }
                item.put("order", 900);
                item.put("builtin", true);
                result.add(item);
            }
        }
        // 宿主内置入口（不在插件清单里：首页 / 项目设置 / 项目管理 / 设置各页 / 8 个工作类型）
        for (Map<String, Object> entry : hostEntries(ctx)) {
            Object key = entry.get("key");
            if (key != null && seen.add(key.toString())) {
                result.add(entry);
            }
        }
        return result;
    }

    /**
     * 宿主内置入口（**资源文件** {@code db/layout/host-entries.json}，不是代码常量——遵「不硬编码」铁律）。
     *
     * <p>两类：① 宿主自带页面（首页 / 项目设置 / 项目管理 / 设置各页）；② **工作类型节点**
     * （{@code type:xxx}）——它们不是菜单，是「切工作空间第三维」的入口，出厂默认方案 4 的
     * 左栏类型树就靠它们。</p>
     *
     * <p><b>管理员专属的入口按调用者角色过滤</b>：设置各页只有平台管理员能进，
     * 非管理员的清单里就不该出现它们（编排≠授权的另一面：编进去也点不动）。</p>
     */
    private List<Map<String, Object>> hostEntries(ScriptContext ctx) {
        boolean admin = LayoutSupport.isAdmin(ctx);
        List<Map<String, Object>> staticEntries = HostEntries.load().entries();
        List<Map<String, Object>> staticTypes = new ArrayList<>();
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map<String, Object> entry : staticEntries) {
            if (Boolean.TRUE.equals(entry.get("adminOnly")) && !admin) {
                continue;
            }
            String key = entry.get("key") == null ? "" : entry.get("key").toString();
            // 工作类型节点（带 type 字段的 type:xxx；type:current 宏节点不含 type，照常走静态）：
            // S-86 stage 2 起由 sys_work_type 动态生成替换（enabled 过滤在 SQL），静态项只作回落
            if (key.startsWith("type:") && entry.containsKey("type")) {
                staticTypes.add(entry);
                continue;
            }
            result.add(entry);
        }
        List<Map<String, Object>> dynamicTypes = WorkTypes.list(data);
        if (dynamicTypes != null) {
            for (Map<String, Object> type : dynamicTypes) {
                Map<String, Object> node = new LinkedHashMap<>();
                node.put("key", "type:" + type.get("code"));
                node.put("label", type.get("name"));
                if (type.get("entryPath") != null) {
                    node.put("path", type.get("entryPath"));
                }
                node.put("type", type.get("code"));
                if (type.get("icon") != null) {
                    node.put("icon", type.get("icon"));
                }
                result.add(node);
            }
        } else {
            result.addAll(staticTypes);
        }
        return result;
    }

    /** catalog 单项：统一形状（key / label / path / icon / permission / parent / order / builtin / workTypes）。 */
    private static Map<String, Object> item(Map<String, Object> menu) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("key", menu.get("key"));
        item.put("label", menu.get("title"));
        item.put("path", menu.get("path"));
        item.put("icon", menu.get("icon"));
        item.put("permission", menu.get("permission"));
        item.put("parent", menu.get("parent"));
        item.put("order", menu.get("order"));
        // 菜单归属的工作类型（清单 menus[].workTypes）：外壳「当前类型」组按它过滤——
        // 一个页面属于哪个类型由插件声明（数据），不由前端写死（S-80）
        if (menu.get("workTypes") instanceof List<?> types && !types.isEmpty()) {
            item.put("workTypes", types);
        }
        item.put("builtin", true);
        return item;
    }

    /** 当前生效方案（含编排内容）；一档都没命中时回落到**出厂默认**。 */
    private Map<String, Object> active(ScriptContext ctx) {
        String client = clientOf(ctx);
        Map<String, Object> scheme = store.resolveActive(
                LayoutSupport.userId(ctx), LayoutSupport.rolesOf(ctx), LayoutSupport.projectId(ctx, data), client);
        if (scheme == null) {
            scheme = store.defaultOf(LayoutStore.SCOPE_PLATFORM, client);
        }
        if (scheme == null) {
            // 连出厂默认都没种（首次启动竞态或表被清）：回落到内置资源，壳不至于空白
            Map<String, Object> fallback = new LinkedHashMap<>();
            fallback.put("code", LayoutStore.BUILTIN_DEFAULT_CODE);
            fallback.put("name", "出厂默认（双栏工作台）");
            fallback.put("client", client);
            fallback.put("scope", LayoutStore.SCOPE_PLATFORM);
            fallback.put("builtin", true);
            fallback.put("payload", builtinPayload());
            return fallback;
        }
        Map<String, Object> result = new LinkedHashMap<>(scheme);
        result.put("client", client);
        return result;
    }

    /** 方案详情（含编排内容）。 */
    private Map<String, Object> scheme(ScriptContext ctx, long id) {
        Map<String, Object> scheme = store.byId(id);
        if (scheme == null) {
            throw ApiException.notFound("布局方案不存在");
        }
        LayoutSupport.requireReadable(ctx, data, scheme);
        return scheme;
    }

    /** 新建方案：个人方案仅本人可建；平台 / 角色 / 项目档需相应权限。 */
    private Map<String, Object> create(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String scope = scopeOf(body, LayoutStore.SCOPE_USER);
        String client = clientOfBody(body);
        String owner = ownerOf(ctx, scope, body);
        LayoutSupport.requireWritable(ctx, data, scope, owner);
        String code = text(body.get("code"));
        if (code == null || code.isEmpty()) {
            // 毫秒时间戳 + 纳秒尾缀：同一毫秒内连建多个（批量场景/快测试）也不撞编码
            code = "custom-" + System.currentTimeMillis() + "-" + (System.nanoTime() % 100000);
        }
        if (store.byCode(code) != null) {
            throw ApiException.conflict("方案编码已存在");
        }
        String payload = payloadOf(body);
        long id = store.insert(code, textOr(body.get("name"), "未命名方案"), client, scope, owner,
                payload, false, false, Timestamps.now());
        return Map.of("id", id, "code", code);
    }

    /** 改方案（名称 + 编排内容）；内置方案不可直接改（先复制）。 */
    private Map<String, Object> update(ScriptContext ctx, long id) {
        Map<String, Object> scheme = store.byId(id);
        if (scheme == null) {
            throw ApiException.notFound("布局方案不存在");
        }
        String scope = String.valueOf(scheme.get("scope"));
        String owner = LayoutSupport.ownerOf(scheme);
        LayoutSupport.requireWritable(ctx, data, scope, owner);
        if (truthy(scheme.get("builtin"))) {
            throw ApiException.business("出厂预置方案不可直接修改，请先复制一份");
        }
        Map<String, Object> body = ctx.request.body();
        String name = textOr(body.get("name"), String.valueOf(scheme.get("name")));
        String payload = body.containsKey("payload") ? payloadOf(body) : (String) scheme.get("payload");
        store.update(id, name, payload, Timestamps.now());
        return Map.of("updated", true, "id", id);
    }

    /** 删方案：内置方案不可删；已是默认的方案删掉后该档回落上一档。 */
    private Map<String, Object> remove(ScriptContext ctx, long id) {
        Map<String, Object> scheme = store.byId(id);
        if (scheme == null) {
            throw ApiException.notFound("布局方案不存在");
        }
        String scope = String.valueOf(scheme.get("scope"));
        String owner = LayoutSupport.ownerOf(scheme);
        LayoutSupport.requireWritable(ctx, data, scope, owner);
        if (truthy(scheme.get("builtin"))) {
            throw ApiException.business("出厂预置方案不可删除");
        }
        store.delete(id);
        return Map.of("deleted", true, "id", id);
    }

    /** 设为该作用域的默认档（每档有且只有一个默认）。 */
    private Map<String, Object> activate(ScriptContext ctx, long id) {
        Map<String, Object> scheme = store.byId(id);
        if (scheme == null) {
            throw ApiException.notFound("布局方案不存在");
        }
        String scope = String.valueOf(scheme.get("scope"));
        String owner = LayoutSupport.ownerOf(scheme);
        LayoutSupport.requireWritable(ctx, data, scope, owner);
        String client = scheme.get("client") == null ? "pc" : String.valueOf(scheme.get("client"));
        store.setDefault(id, scope, client, owner, Timestamps.now());
        return Map.of("activated", true, "id", id, "scope", scope, "owner", owner);
    }

    /** 复制一份（改出厂预置前先复制）：新方案归本人（USER 档），名字加「（副本）」。 */
    private Map<String, Object> duplicate(ScriptContext ctx, long id) {
        Map<String, Object> source = store.byId(id);
        if (source == null) {
            throw ApiException.notFound("布局方案不存在");
        }
        LayoutSupport.requireReadable(ctx, data, source);
        String code = "copy-" + source.get("code") + "-" + System.currentTimeMillis();
        // 端维度随源方案：手机端的方案复制出来仍该是手机端的
        String client = source.get("client") == null ? "pc" : String.valueOf(source.get("client"));
        long newId = store.insert(code, String.valueOf(source.get("name")) + "（副本）", client,
                LayoutStore.SCOPE_USER, "user:" + LayoutSupport.userId(ctx), String.valueOf(source.get("payload")),
                false, false, Timestamps.now());
        return Map.of("id", newId, "code", code);
    }

    /** 端维度：请求参数 {@code client} 优先，缺省 pc。 */
    private static String clientOf(ScriptContext ctx) {
        String client = ctx.request.param("client");
        // 注意：List.of 建的不可变列表在 contains(null) 时抛 NPE——先判空再问它
        return client != null && CLIENTS.contains(client) ? client : "pc";
    }

    private static String clientOfBody(Map<String, Object> body) {
        String client = text(body.get("client"));
        return client != null && CLIENTS.contains(client) ? client : "pc";
    }

    private static String scopeOf(Map<String, Object> body, String fallback) {
        String scope = text(body.get("scope"));
        if (scope == null) {
            return fallback;
        }
        scope = scope.toUpperCase();
        return List.of(LayoutStore.SCOPE_PLATFORM, LayoutStore.SCOPE_ROLE,
                LayoutStore.SCOPE_PROJECT, LayoutStore.SCOPE_USER).contains(scope) ? scope : fallback;
    }

    /** 归属标识：PLATFORM 为空；其余按 scope 推导（USER=本人、PROJECT=当前项目、ROLE=角色 code）。 */
    private String ownerOf(ScriptContext ctx, String scope, Map<String, Object> body) {
        switch (scope) {
            case LayoutStore.SCOPE_USER -> {
                Long id = LayoutSupport.userId(ctx);
                return id == null ? null : "user:" + id;
            }
            case LayoutStore.SCOPE_PROJECT -> {
                String given = text(body.get("owner"));
                if (given != null) {
                    return given;
                }
                Long id = LayoutSupport.projectId(ctx, data);
                return id == null ? null : "project:" + id;
            }
            case LayoutStore.SCOPE_ROLE -> {
                String given = text(body.get("owner"));
                if (given == null) {
                    return null;
                }
                // 归一前缀：调用方可能直接给角色 code（ADMIN），也可能已带前缀
                return given.startsWith("role:") ? given : "role:" + given;
            }
            default -> {
                return null;
            }
        }
    }

    /** 编排内容（payload）：直接给 JSON 字符串，或给对象（后端转字符串存）。 */
    @SuppressWarnings("unchecked")
    private static String payloadOf(Map<String, Object> body) {
        Object payload = body.get("payload");
        if (payload == null) {
            // 前端也可能把编排内容**平铺**在请求体里（顶层就有 kind / regions）——整份 body 即编排内容
            payload = body.get("regions") == null ? null : body;
        }
        if (payload == null) {
            return "{}";
        }
        if (payload instanceof String) {
            return (String) payload;
        }
        return JSON.writeValueAsString(payload);
    }

    private static String text(Object value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.toString().trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String textOr(Object value, String fallback) {
        String text = text(value);
        return text == null ? fallback : text;
    }

    private static boolean truthy(Object value) {
        if (value == null) {
            return false;
        }
        return value instanceof Boolean ? (Boolean) value : ((Number) value).intValue() != 0;
    }

    /**
     * 出厂默认方案的编排内容（**资源文件**，不是代码常量）。
     *
     * <p>读不到时回落到一份最小编排（顶栏 + 左栏空组）——壳能起来，内容少而不是崩。</p>
     */
    static String builtinPayload() {
        try (InputStream stream = LayoutRoutes.class.getClassLoader().getResourceAsStream(BUILTIN_RESOURCE)) {
            if (stream == null) {
                log.warn("缺少出厂布局方案资源：{}", BUILTIN_RESOURCE);
                return "{\"kind\":\"sider-only\",\"regions\":{\"top\":{\"items\":[]},\"sider\":{\"groups\":[]}}}";
            }
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            log.warn("读取出厂布局方案资源失败：{}", ex.getMessage());
            return "{\"kind\":\"sider-only\",\"regions\":{\"top\":{\"items\":[]},\"sider\":{\"groups\":[]}}}";
        }
    }

    /** 首次启动时种入出厂默认方案（幂等）。 */
    public void seedBuiltin() {
        store.seedBuiltinDefault(builtinPayload(), Timestamps.now());
    }

    /** 内核 SQL 目录里的布局语句（供自检脚本引用，避免 key 写错才发现）。 */
    static String sqlKey(String key) {
        return SqlCatalog.sql(key);
    }
}
