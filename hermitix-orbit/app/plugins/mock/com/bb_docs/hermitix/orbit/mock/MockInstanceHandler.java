package com.bb_docs.hermitix.orbit.mock;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 挡板**实例台账**（`/api/v1/mock-instances`，`mock:view` 读，`mock:manage` 写）——S-92。
 *
 * <p>运行时是外部 disguiser；本接口只管台账：一个实例 = 一台机器（`nodeId`）上跑的一个
 * disguiser 进程（`httpPort`）。**平台管理的实例（`external=0`）`nodeId` 必填**——挡板是
 * 「关联系统」替身，须部署到独立环境（禁平台本机，S-94）；`deployForm` 选容器 / 虚机形态，
 * `poolId` 记部署环境池。`external=1` 的行是外部已有挡板的登记（平台不部署、不启停、不下发），
 * 与平台管的实例同表不另立。</p>
 *
 * <ul>
 *   <li>`GET`——列表（带机器名）；</li>
 *   <li>`POST`（`name` 必填；`systemCode` / `projectId` / `nodeId` / `httpPort` / `workDir` /
 *       `deployArtifactId` / `deployForm` / `poolId` / `external` / `description` 选填）；</li>
 *   <li>`PUT|DELETE /{id}`——改 / 删。</li>
 * </ul>
 */
public class MockInstanceHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String path = ctx.request.path == null ? "" : ctx.request.path;
        // 部署闭环（S-92b）：状态写回由独立小路由挂（MockInstanceOps），这里只留纯 CRUD
        if (path.endsWith("/status")) {
            return setStatus(ctx);
        }
        // 记「最后下发时间」（S-221）：与状态写回同理——下发是前端编排的，
        // 后端不知道它什么时候完成，只能由前端回写。
        if (path.endsWith("/dispatched")) {
            return markDispatched(ctx);
        }
        // 实例级 conf 读写（S-182 P1，40 册 §3.3）：nginx.conf 的存储真源是 mock_instance.conf_body，
        // 独立小口进出（同 /status、/dispatched「只写小口」先例）——实例 insert/update **不带**该列。
        if (path.endsWith("/conf")) {
            String confMethod = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
            if ("GET".equals(confMethod)) {
                return getConf(ctx);
            }
            if ("PUT".equals(confMethod)) {
                return saveConf(ctx);
            }
            return ctx.error(405, "方法不支持");
        }

        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        if ("GET".equals(method)) {
            // 无 id 段 = 列表；有 = 详情
            if (ctx.request.pathVars == null || ctx.request.pathVars.get("id") == null) {
                return ctx.ok(list(ctx));
            }
            Map<String, Object> row = ctx.db.one(ctx.sql("mock.instance.get"),
                    Arrays.asList(ctx.pathId()));
            if (row == null) {
                return ctx.error(1004, "挡板实例不存在");
            }
            return ctx.ok(row);
        }
        if ("DELETE".equals(method)) {
            if (ctx.db.one(ctx.sql("mock.instance.exists"), Arrays.asList(ctx.pathId())) == null) {
                return ctx.error(1004, "挡板实例不存在");
            }
            ctx.db.execute(ctx.sql("mock.instance.delete"), Arrays.asList(ctx.now(), ctx.pathId()));
            return ctx.ok(Map.of("deleted", true));
        }
        Map<String, Object> body = ctx.request.body();
        String name = text(body.get("name"));
        if (name == null) {
            return ctx.error(1001, "实例名不能为空");
        }
        // 项目内唯一（S-173）。**数据库层拦不住空 project_id**（MySQL 的 NULL 不参与唯一判断），
        // 故服务端必须查一次——否则「平台级同名实例」可以建任意多个，页面 / 打包 / 下发都分不清。
        Object projectId = body.get("projectId");
        long busy = countName(ctx, name, projectId, "PUT".equals(method) ? ctx.pathId() : 0);
        if (busy > 0) {
            return ctx.error(1005, "同项目下已有同名挡板实例：" + name + "（换个名，或先停用旧的）");
        }
        Integer httpPort = body.get("httpPort") instanceof Number ? ((Number) body.get("httpPort")).intValue() : null;
        if (httpPort == null) {
            httpPort = 11000;
        }
        if (httpPort < 1 || httpPort > 65535) {
            return ctx.error(1001, "端口非法（1-65535）");
        }
        int external = flag(body.get("external"));
        Object nodeId = body.get("nodeId");
        // 禁平台本机（S-94）：平台管理的实例必须有部署机器——挡板是「关联系统」替身，须活在
        // SUT 可达的独立环境里；平台本机不是关联系统环境（前端只提供 REMOTE 机器可选）。
        if (external == 0 && nodeId == null) {
            return ctx.error(1001, "平台管理的挡板实例必须指定部署机器（挡板不支持部署到平台本机）");
        }
        String deployForm = text(body.get("deployForm"));
        if (deployForm == null) {
            deployForm = "CONTAINER";
        }
        if (!"CONTAINER".equals(deployForm) && !"VM".equals(deployForm)) {
            return ctx.error(1001, "部署形态只能是 CONTAINER / VM");
        }
        // **运行时实现**（S-234 P3）：填了就必须是真实现——否则实例指向一个不存在的运行时，
        // 到部署时才报「找不到动作」，**现象与原因隔着好几层**。
        // 空 = 未指定（回落内置默认 disguiser，见 MockRuntimeHandler 的种子）。
        String runtimeCode = text(body.get("runtimeCode"));
        if (runtimeCode != null && !runtimeCode.isEmpty()) {
            Map<String, Object> runtime = ctx.db.one(ctx.sql("mock.runtime.get"), Arrays.asList(runtimeCode));
            if (runtime == null) {
                return ctx.error(1001, "运行时不存在：" + runtimeCode + "（先到「挡板管理 › 运行时」里选一个）");
            }
        } else {
            runtimeCode = null;
        }
        // 池治理部署目标（S-97）：挂了环境池，机器必须是该池成员——池才真正「管」部署环境。
        // （P5/S-215 池合并后成员表在 ops 域：经 ops.pool.members 读属主表，强校验保留。）
        Object poolId = body.get("poolId");
        if (poolId != null && asLong(poolId) > 0 && nodeId != null) {
            boolean member = false;
            for (Map<String, Object> m : ctx.db.list(ctx.sql("mock.pool.members"), Arrays.asList(asLong(poolId)))) {
                if (asLong(m.get("nodeId")) == asLong(nodeId)) {
                    member = true;
                    break;
                }
            }
            if (!member) {
                return ctx.error(1001, "所选机器不在该环境池内（先把它加进池，或换一台池内机器）");
            }
        }
        String now = ctx.now();
        if ("POST".equals(method)) {
            List<Object> params = new ArrayList<>();
            params.add(name);
            params.add(text(body.get("systemCode")));
            params.add(body.get("projectId"));
            params.add(nodeId);
            params.add(httpPort);
            params.add(text(body.get("workDir")));
            params.add(body.get("deployArtifactId"));
            params.add(deployForm);
            params.add(runtimeCode);
            params.add(body.get("poolId"));
            params.add(external);
            params.add(text(body.get("description")));
            params.add(now);
            params.add(now);
            long id = ctx.db.insert(ctx.sql("mock.instance.insert"), params);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            return ctx.ok(result);
        }
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("mock.instance.exists"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "挡板实例不存在");
        }
        ctx.db.execute(ctx.sql("mock.instance.update"), Arrays.asList(
                name, text(body.get("systemCode")), body.get("projectId"), nodeId,
                httpPort, text(body.get("workDir")), body.get("deployArtifactId"),
                deployForm, runtimeCode, body.get("poolId"), external, text(body.get("description")), now, id));
        return ctx.ok(Map.of("id", id));
    }

    /** 列表直出（不带机器名）：机器名由前端用运维中心的 `GET /ops/nodes` 对上——插件间不互读表。 */
    /**
     * 挡板列表（S-225）：**分页 + 筛选**。
     *
     * <p><b>为什么加分页</b>：此前是**全量返回**（{@code order by id desc}）——
     * 挡板一多，这个接口就把整个台账拉回来，前端再自己过滤，**规模越大越卡**。
     * 「挡板多的时候不好用」的**另一半**在服务端（不只是前端缺列表页）。</p>
     *
     * <p><b>筛选入参</b>：{@code keyword}（名称 / 归属系统 / 描述三路匹配）·
     * {@code port}（端口**等值**）· {@code systemCode}（按归属系统筛）· {@code status}（按状态筛）——
     * 都是**「挡板多」时的刚需**（决策记录 §1.6）。</p>
     *
     * <p><b>端口为什么是等值而不是 like</b>：整数列 like 字符串要靠隐式类型转换，
     * 而 {@code cast(... as char)} 在 SQLite 与 MySQL 上**语法不同**——跨方言的雷。
     * 端口是数字，用户输入端口时前端传**数字**即可，两方言都安全。</p>
     *
     * <p><b>排序白名单</b>：排序固定按 id 倒序（最新在前），**绝不把用户原文拼进 order by**
     * ——同 S-48 的口径。</p>
     */
    private Map<String, Object> list(ScriptContext ctx) {
        StringBuilder where = new StringBuilder(ctx.sql("mock.instance.listWhere"));
        List<Object> params = new ArrayList<>();

        String keyword = text(ctx.request.param("keyword"));
        if (keyword != null) {
            where.append(ctx.sql("mock.instance.listWhereKeyword"));
            String like = "%" + keyword + "%";
            params.add(like);
            params.add(like);
            params.add(like);
        }
        String port = text(ctx.request.param("port"));
        if (port != null) {
            // 端口**必须**是数字才参与筛选：不是数字就当没填（不把用户原文塞进整数列比较）
            Long portValue = parsePort(port);
            if (portValue != null) {
                where.append(ctx.sql("mock.instance.listWherePort"));
                params.add(portValue);
            }
        }
        String systemCode = text(ctx.request.param("systemCode"));
        if (systemCode != null) {
            where.append(ctx.sql("mock.instance.listWhereSystem"));
            params.add(systemCode);
        }
        String status = text(ctx.request.param("status"));
        if (status != null) {
            where.append(ctx.sql("mock.instance.listWhereStatus"));
            params.add(status.toUpperCase(java.util.Locale.ROOT));
        }

        // 拼接时**显式补空格**：SQL 目录里的片段靠「前导 / 尾随空格」分隔，
        // 但编辑器 / 格式化工具可能吃掉行尾空格 ⇒ 拼出 `from mock_instance iwhere ...`
        // ⇒ SQLite 报 unrecognized token（实测踩到，2026-11-09）。
        // **不依赖目录里的空格**，拼接处自己保证分隔——这是更可靠的做法。
        String selectSql = ctx.sql("mock.instance.list") + " " + where + ctx.sql("mock.instance.listOrder");
        String countSql = ctx.sql("mock.instance.listCount") + " " + where;
        return ctx.db.page(selectSql, countSql, params, ctx.getPageNum(), ctx.getPageSize());
    }

    /**
     * 状态写回（`POST /{id}/status`，body `{status}`，S-92b）——**不是用户想填啥就填啥**：
     * 只认 RUNNING / STOPPED / UNKNOWN 三个由部署/停止动作结果与探测产生的值。
     * 谁来调：「挡板工具」页跑完编排动作后按运行结果回写；不在后端代调（mock 不跨插件
     * 订阅 ops 的运行事件——那条路要读 ops 的表，插件解耦不允许）。
     */
    private Object setStatus(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("mock.instance.exists"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "挡板实例不存在");
        }
        Object raw = ctx.request.body().get("status");
        String status = raw == null ? null : raw.toString().trim().toUpperCase();
        if (!"RUNNING".equals(status) && !"STOPPED".equals(status) && !"UNKNOWN".equals(status)) {
            return ctx.error(1001, "状态只能是 RUNNING / STOPPED / UNKNOWN");
        }
        ctx.db.execute(ctx.sql("mock.instance.setStatus"),
                Arrays.asList(status, ctx.now(), id));
        return ctx.ok(Map.of("id", id, "status", status));
    }

    /**
     * 记「最后下发时间」（`POST /{id}/dispatched`，S-221）。
     *
     * <p><b>为什么要单独一个口</b>：下发是**前端编排**的（走 ops 的「挡板下发」动作），
     * 后端**不知道**它什么时候完成——只能由前端在编排跑完后回写。
     * 这与 {@code /status} 同理（部署/停止的结果也是前端回写的）。</p>
     *
     * <p><b>为什么要记</b>：此前**完全没有**「目标机上现在跑的是哪版规则」这个信息，
     * 用户只能反复重发。「下发到底干嘛」说不清，运维上的真实后果就是这条信息缺失。</p>
     */
    private Object markDispatched(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("mock.instance.exists"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "挡板实例不存在");
        }
        ctx.db.execute(ctx.sql("mock.instance.markDispatched"), Arrays.asList(ctx.now(), id));
        return ctx.ok(Map.of("id", id, "lastDispatchTime", ctx.now()));
    }

    /**
     * 读实例级 conf（`GET /{id}/conf`，S-182 P1）：返回 `{confBody}`，null = 未编辑。
     *
     * <p>真源与打包共用 {@code mock.instance.get} 一条查询（**一处定义**）——conf 口不另写 select。</p>
     */
    private Object getConf(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(ctx.sql("mock.instance.get"), Arrays.asList(ctx.pathId()));
        if (row == null) {
            return ctx.error(1004, "挡板实例不存在");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("confBody", row.get("confBody"));
        return ctx.ok(out);
    }

    /**
     * 写实例级 conf（`PUT /{id}/conf`，body `{confBody}`，S-182 P1）——**只写小口**。
     *
     * <p>为什么独立于实例 insert/update：实例表单整体保存**不带该列**（SQL 里就没这列），
     * 改个实例名不会把 conf 清掉；conf 只经这一个口进出（40 册 §3.3）。</p>
     */
    private Object saveConf(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("mock.instance.exists"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "挡板实例不存在");
        }
        Object raw = ctx.request.body().get("confBody");
        String confBody = raw == null ? null : raw.toString();
        ctx.db.execute(ctx.sql("mock.instance.conf.save"), Arrays.asList(confBody, ctx.now(), id));
        return ctx.ok(Map.of("id", id, "saved", true));
    }

    /**
     * 同项目内同名实例数（S-173）。`excludeId` 让编辑时排除自己，否则「只改名不改其他字段」会被自己的行挡住。
     *
     * <p>`projectId` 传 null 表示**平台级**实例——SQL 里用 `is null` 比（MySQL 的 NULL 不等于任何值，
     * 也不能 `= null`）。四个实参依次是 name / excludeId / projectId / projectId。</p>
     */
    private static long countName(ScriptContext ctx, String name, Object projectId, long excludeId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("mock.instance.countName"),
                Arrays.asList(name, excludeId, projectId, projectId));
        return row == null || row.get("c") == null ? 0 : ((Number) row.get("c")).longValue();
    }

    private static long asLong(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private static int flag(Object value) {
        if (value instanceof Boolean) {
            return (Boolean) value ? 1 : 0;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue() != 0 ? 1 : 0;
        }
        return value != null && ("1".equals(value.toString()) || "true".equalsIgnoreCase(value.toString())) ? 1 : 0;
    }

    private static String text(Object value) {
        return value == null || value.toString().trim().isEmpty() ? null : value.toString().trim();
    }

    /**
     * 解析端口：**必须是数字**才认（不是数字 ⇒ 当没填这个筛选条件）。
     *
     * <p>不把用户原文塞进整数列比较——那是注入面。</p>
     */
    private static Long parsePort(String raw) {
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
