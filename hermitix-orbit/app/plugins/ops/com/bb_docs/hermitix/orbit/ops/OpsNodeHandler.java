package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **资源**：设备（{@code ops_node}）的增删改查。
 *
 * <p>一台设备 = 一个可寻址的执行目标。S-189 起 `kind`（LOCAL/REMOTE 两个硬编码值）废除，
 * 改由**设备类型**（`ops_device_type`）的 `access` 决定执行路径：本地型同步起子进程、
 * 其余经 PULL 通道由那台机器的 agent 领取执行。</p>
 *
 * <p>设备分组用 {@code tags}（逗号分隔）而**不是**组表 + 成员表：组从不需要独立 CRUD，
 * 旧模型为它建两张表（{@code ops_host_group} + {@code ops_host_group_member}）是过度设计。</p>
 */
public class OpsNodeHandler implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        Long id = ctx.request.pathVar("id") == null ? null : ctx.pathId();
        switch (method) {
            case "GET":
                if (id == null) {
                    return list(ctx);
                }
                // 「谁在用这台设备」明细（S-234 P6 设备侧，照池侧 usages 的落法）；path 空安全（直调测试不设 path）
                if (ctx.request.path != null && ctx.request.path.endsWith("/usages")) {
                    if (ctx.db.one(ctx.sql("node.exists"), Arrays.asList(ctx.pathId())) == null) {
                        return ctx.error(1004, "机器不存在");
                    }
                    return ctx.ok(OpsNodeUsage.usages(ctx, ctx.pathId()));
                }
                return detail(ctx, id);
            case "POST":
                return save(ctx, null);
            case "PUT":
                return id == null ? ctx.error(1001, "缺少 machine id") : save(ctx, id);
            case "DELETE":
                return id == null ? ctx.error(1001, "缺少 machine id") : delete(ctx, id);
            default:
                return ctx.error(405, "方法不支持");
        }
    }

    /** 列表。机器全部由用户显式登记，**不自动种入任何东西**。 */
    private Object list(ScriptContext ctx) {
        return ctx.ok(ctx.db.list(ctx.sql("node.list")));
    }

    private Object detail(ScriptContext ctx, long id) {
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("node.list"));
        for (Map<String, Object> item : rows) {
            if (OpsSupport.asLong(item.get("id")) == id) {
                return ctx.ok(item);
            }
        }
        return ctx.error(1004, "机器不存在");
    }

    private Object save(ScriptContext ctx, Long id) {
        Map<String, Object> body = ctx.request.body();
        String name = OpsSupport.text(body.get("name"));
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "机器名不能为空");
        }
        // 设备类型（S-189）：必须是已登记的类型——`device_type` 是**引用**，
        // 写个不存在的类型会让设备的接入方式变成悬空引用。
        //
        // 先补种内置类型：设备类型表是**新建表**，老库 / 未读过 device-types 的库里是空的，
        // 此时连「执行机 / 平台本机」都不存在 —— 首个设备就被拒，用户无从下手。
        // 幂等（按名跳过已存在的），用户改过的保留。
        OpsDeviceTypeHandler.seedBuiltin(ctx);
        String deviceType = OpsSupport.nonEmpty(body.get("deviceType"), "服务器");
        Map<String, Object> exists = ctx.db.one(ctx.sql("device.typeExists"), Arrays.asList(deviceType));
        if (exists == null || OpsSupport.asLong(exists.get("c")) == 0) {
            return ctx.error(1001, "未知的设备类型：" + deviceType + "（先在「设备资源 › 设备类型」登记）");
        }
        if (id == null) {
            if (nameTaken(ctx, name)) {
                return ctx.error(1005, "同名机器已存在");
            }
        } else {
            // 改已有设备：行必须真实存在，且改名不得撞**别的**机器名（与新建同口径，S-205）。
            if (ctx.db.one(ctx.sql("node.exists"), Arrays.asList(id)) == null) {
                return ctx.error(1004, "机器不存在");
            }
            Map<String, Object> dup = ctx.db.one(ctx.sql("node.existsNameExcl"), Arrays.asList(name, id));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名机器已存在");
            }
        }
        String deviceParams = OpsSupport.text(body.get("deviceParams"));
        String now = ctx.now();
        if (id == null) {
            long nodeId = ctx.db.insert(ctx.sql("node.insert"), Arrays.asList(
                    name, deviceType, deviceParams, OpsSupport.text(body.get("address")),
                    OpsSupport.text(body.get("tags")), OpsSupport.text(body.get("description")),
                    "UNKNOWN", now, now));
            return ctx.ok(Map.of("id", nodeId, "saved", true));
        }
        ctx.db.execute(ctx.sql("node.update"), Arrays.asList(
                name, deviceType, deviceParams, OpsSupport.text(body.get("address")),
                OpsSupport.text(body.get("tags")), OpsSupport.text(body.get("description")), now, id));
        return ctx.ok(Map.of("id", id, "saved", true));
    }

    /** 同名（未删）机器是否已存在。SQL 已按 count(1) 取别名，取不到按 0 算。 */
    private static boolean nameTaken(ScriptContext ctx, String name) {
        Map<String, Object> row = ctx.db.one(ctx.sql("node.existsName"), Arrays.asList(name));
        return row != null && OpsSupport.asLong(row.get("c")) > 0;
    }

    private Object delete(ScriptContext ctx, long id) {
        // 顺带补存在性校验：此前删不存在的 id 也回 deleted:true（S-205 同族「凭空成功」）
        if (ctx.db.one(ctx.sql("node.exists"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "机器不存在");
        }
        // 引用保护（S-234 P6 设备侧）：设备还被池成员关系 / 挡板实例引用就不许删——
        // 先解绑（移出池 / 改实例部署目标）再删；明细见 GET /ops/nodes/{id}/usages。
        // perf 侧不在此列：perf_execution.node_id 是执行期快照，历史记录有意允许悬空（见 OpsNodeUsage 类注释）。
        List<Map<String, Object>> usages = OpsNodeUsage.usages(ctx, id);
        if (!usages.isEmpty()) {
            return ctx.error(1005, "设备仍在使用（" + OpsNodeUsage.summary(usages)
                    + "）——先解绑再删；明细见 GET /ops/nodes/" + id + "/usages");
        }
        ctx.db.execute(ctx.sql("node.delete"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }
}
