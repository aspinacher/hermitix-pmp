package com.bb_docs.hermitix.orbit.ops;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **设备类型**（`/api/v1/ops/device-types`，`ops:view` 读，`ops:action` 写）——S-189。
 *
 * <p>挡板、压测引擎等都要有「设备资源池」（S-186）。池里装的是**设备**，
 * 而一台设备是什么、怎么接入，由**设备类型**决定。类型**数据化**（这张表）
 * 而不是写死在 `ops_node.kind` 的两个值里——用户要能加「容器集群」这类新类型。</p>
 *
 * <p>内置五种按名幂等种入（`builtin=1`，可改但**不可删**——「平台本机」废除 `kind` 后是本机
 * 同步执行的唯一入口，删掉它便再无设备能原地执行）；用户自建的可改可删，但**有设备还挂着时禁删**
 * （否则那批设备的 `device_type` 立刻成悬空引用）。</p>
 */
public class OpsDeviceTypeHandler implements ApiHandler {

    /**
     * 内置类型（S-189）：名字 · 用途标识 · 接入方式 · **是否本机同步执行** · 接入参数模板 · 说明。
     *
     * <p>{@code access} 值域与 {@code OpsSupport} 的本地型集合**一处定义**：废除 `kind` 后
     * 「平台本机」无处安放，故内置里**必须有一个本地型**（`LOCAL`），否则 `ops_node` 全表判远程、
     * 本机同步执行（部署 / 检查在原地跑）这条路径就静默消失了。</p>
     *
     * <p><b>第 4 位是「是否本机同步执行」</b>（S-227）——此前这个判据**写死在代码里**
     * （{@code LOCAL_ACCESSES = {"LOCAL"}}）：用户自定义一种接入方式后平台就不认。
     * 现在**随类型数据化**：哪种接入方式在本机同步执行，是类型的属性。</p>
     */
    private static final List<String[]> BUILTIN = List.of(
            new String[]{"平台本机", "PERF", "LOCAL", "1", "{}", "平台容器自身——同步起子进程执行，不经 agent"},
            new String[]{"执行机", "PERF", "AGENT", "0", "{\"令牌\":\"agent 认领令牌，留空则不校验\"}", "跑着 agent、经 PULL 通道领任务执行的机器（原 REMOTE）"},
            new String[]{"服务器", "PERF", "SSH", "0", "{\"端口\":\"SSH 端口，默认 22\"}", "物理机 / 虚机——最常见的目标，命令经 SSH 下发"},
            new String[]{"容器宿主", "MOCK", "DOCKER", "0", "{\"套接字\":\"docker socket 路径，默认 /var/run/docker.sock\"}", "能跑 docker run 的机器（含用容器模拟的虚机）"},
            new String[]{"容器集群", "MIDDLEWARE", "K8S", "0", "{\"上下文\":\"kubeconfig context 名\"}", "一个 K8s / Swarm 端点——设备是集群，不是单机"});

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        boolean hasId = ctx.request.pathVars != null && ctx.request.pathVars.get("id") != null;
        if ("GET".equals(method)) {
            if (!hasId) {
                seedBuiltin(ctx);
                return ctx.ok(ctx.db.list(ctx.sql("deviceType.list")));
            }
            Map<String, Object> row = ctx.db.one(ctx.sql("deviceType.get"), Arrays.asList(ctx.pathId()));
            return row == null ? ctx.error(1004, "设备类型不存在") : ctx.ok(row);
        }
        if ("DELETE".equals(method)) {
            long id = ctx.pathId();
            Map<String, Object> row = ctx.db.one(ctx.sql("deviceType.get"), Arrays.asList(id));
            if (row == null) {
                return ctx.error(1004, "设备类型不存在");
            }
            // 内置不可删——删除 SQL 里的 `and builtin = 0` 是硬保护，这里必须**先把拒绝说出来**（1005），
            // 不能执行一条 0 行的删除却回 deleted:true——那等于哄用户「删掉了」，刷新一下又回来（S-204）。
            if (OpsSupport.asLong(row.get("builtin")) == 1) {
                return ctx.error(1005, "内置类型不可删除（设备靠类型定接入方式，删了对应设备便无执行入口）");
            }
            // 删除保护：还有设备用着就不许删（否则 device_type 悬空）
            Map<String, Object> used = ctx.db.one(ctx.sql("deviceType.usedByNodes"),
                    Arrays.asList(String.valueOf(row.get("name"))));
            if (used != null && OpsSupport.asLong(used.get("c")) > 0) {
                return ctx.error(1005, "还有设备挂在该类型下（先把它们改成别的类型，再删）");
            }
            ctx.db.execute(ctx.sql("deviceType.delete"), Arrays.asList(id));
            return ctx.ok(Map.of("deleted", true));
        }
        return save(ctx, "POST".equals(method));
    }

    private Object save(ScriptContext ctx, boolean create) {
        Map<String, Object> body = ctx.request.body();
        String name = OpsSupport.text(body.get("name"));
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "类型名不能为空");
        }
        String now = ctx.now();
        if (create) {
            Map<String, Object> dup = ctx.db.one(ctx.sql("deviceType.existsName"), Arrays.asList(name));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                return ctx.error(1005, "同名设备类型已存在");
            }
            long id = ctx.db.insert(ctx.sql("deviceType.insert"),
                    Arrays.asList(name, OpsSupport.text(body.get("domain")),
                            OpsSupport.text(body.get("access")), localExecOf(body),
                            OpsSupport.text(body.get("paramSchema")),
                            OpsSupport.text(body.get("description")), now, now));
            return ctx.ok(Map.of("id", id));
        }
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("deviceType.get"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "设备类型不存在");
        }
        if (OpsSupport.asLong(row.get("builtin")) == 1) {
            return ctx.error(1005, "内置类型不可修改（要改就新建一个同类）");
        }
        ctx.db.execute(ctx.sql("deviceType.update"),
                Arrays.asList(name, OpsSupport.text(body.get("domain")),
                        OpsSupport.text(body.get("access")), localExecOf(body),
                        OpsSupport.text(body.get("paramSchema")),
                        OpsSupport.text(body.get("description")), now, id));
        return ctx.ok(Map.of("id", id));
    }

    /**
     * 读「是否本机同步执行」标志（存库用 0/1）。
     *
     * <p>缺省 **0（不本机同步）**——判不出时按远程更安全（宁可多走一次 PULL，
     * 也不在平台容器里误起子进程）。</p>
     */
    private static int localExecOf(Map<String, Object> body) {
        Object value = body.get("localExec");
        if (value == null) {
            return 0;
        }
        if (value instanceof Boolean bool) {
            return bool ? 1 : 0;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0 ? 1 : 0;
        }
        String text = String.valueOf(value).trim();
        return "1".equals(text) || "true".equalsIgnoreCase(text) ? 1 : 0;
    }

    /** 内置类型按名幂等补种（老库升级后新加的内置类型能补上；已存在的不动，用户改过的保留）。 */
    static void seedBuiltin(ScriptContext ctx) {
        String now = ctx.now();
        for (String[] item : BUILTIN) {
            Map<String, Object> dup = ctx.db.one(ctx.sql("deviceType.existsName"), Arrays.asList(item[0]));
            if (dup != null && OpsSupport.asLong(dup.get("c")) > 0) {
                continue;
            }
            ctx.db.insert(ctx.sql("deviceType.insertBuiltin"),
                    Arrays.asList(item[0], item[1], item[2], item[3], item[4], item[5], now, now));
        }
    }
}
