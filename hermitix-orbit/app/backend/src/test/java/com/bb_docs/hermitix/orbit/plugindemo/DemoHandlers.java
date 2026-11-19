package com.bb_docs.hermitix.orbit.plugindemo;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.HookHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 冒烟测试用的**合成插件处理器**（不在主 classpath 上，由测试打成 jar 装载）。
 *
 * <p>覆盖：普通接口、自带建表脚本 + 事务（连接池=1 的死锁回归）、请求后钩子、
 * 以及「URL → ctx.project / ctx.workType」。</p>
 *
 * @author aspinacher
 * @since 2026-10-06
 */
public final class DemoHandlers {

    private DemoHandlers() {
    }

    /** `GET /api/v1/demo/hello`：返回一句问候与当前用户名。 */
    public static class Hello implements ApiHandler {
        @Override
        public Object handle(ScriptContext ctx) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("message", "hello");
            result.put("who", ctx.user == null ? null : ctx.user.get("username"));
            return ctx.ok(result);
        }
    }

    /**
     * `GET /api/v1/demo/notes`：事务里连续写两次再读回来。
     *
     * <p>这是**连接池大小为 1 时的死锁回归**：事务里再调 ctx.db.* 必须复用同一条连接。</p>
     */
    public static class Notes implements ApiHandler {
        @Override
        public Object handle(ScriptContext ctx) {
            return ctx.ok(ctx.db.tx(() -> {
                ctx.db.execute("insert into demo_note (body) values (?)", Arrays.asList("第一条"));
                ctx.db.execute("insert into demo_note (body) values (?)", Arrays.asList("第二条"));
                return ctx.db.list("select id, body from demo_note order by id");
            }));
        }
    }

    /** `GET /api/v1/demo/hook-log`：读回钩子记下的行。 */
    public static class HookLog implements ApiHandler {
        @Override
        public Object handle(ScriptContext ctx) {
            List<Map<String, Object>> rows = ctx.db.list(
                    "select id, uri, success, create_time as \"createTime\" from demo_hook order by id");
            for (Map<String, Object> row : rows) {
                Object success = row.get("success");
                row.put("success", success == null ? null : ((Number) success).intValue() != 0);
            }
            return ctx.ok(rows);
        }
    }

    /** `GET /api/v1/projects/{slug}/functional/echo`：回显内核解析出的「当前项目 / 工作类型」。 */
    public static class Echo implements ApiHandler {
        @Override
        public Object handle(ScriptContext ctx) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("slug", ctx.project == null ? null : ctx.project.get("slug"));
            result.put("workType", ctx.workType);
            return ctx.ok(result);
        }
    }

    /** 请求后钩子：把每次接口调用记一笔（验证内核的钩子机制真的被调用）。 */
    public static class AfterRequest implements HookHandler {
        @Override
        public void handle(ScriptContext ctx) {
            Map<String, Object> summary = ctx.response == null ? Map.of() : ctx.response;
            boolean success = Boolean.TRUE.equals(summary.get("success"));
            ctx.db.execute("insert into demo_hook (uri, success, create_time) values (?, ?, ?)",
                    Arrays.asList(ctx.request.path, success ? 1 : 0, ctx.now()));
        }
    }

    /** 本类会生成的 class 资源路径（打 jar 时用）。 */
    public static List<String> classResources() {
        List<String> names = new ArrayList<>();
        for (String simple : List.of("DemoHandlers", "DemoHandlers$Hello", "DemoHandlers$Notes",
                "DemoHandlers$HookLog", "DemoHandlers$Echo", "DemoHandlers$AfterRequest")) {
            names.add("com/bb_docs/hermitix/orbit/plugindemo/" + simple + ".class");
        }
        return names;
    }
}
