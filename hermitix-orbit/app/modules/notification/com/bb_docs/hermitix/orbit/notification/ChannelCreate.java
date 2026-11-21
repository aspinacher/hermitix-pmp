package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 新建通知渠道（`POST /api/v1/notification-channels`，需 `notification:manage`）。 */
public class ChannelCreate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> body = ctx.request.body();
        String name = body.get("name") == null ? null : body.get("name").toString().trim();
        if (name == null || name.isEmpty()) {
            return ctx.error(1001, "渠道名称不能为空");
        }
        if (ChannelSupport.countName(ctx, name, 0L) > 0) {
            return ctx.error(1005, "已存在同名通知渠道：" + name + "（换个名，或先删旧的）");
        }
        Object typeValue = body.get("type");
        String type = typeValue == null || typeValue.toString().isEmpty() ? "EMAIL" : typeValue.toString();
        if (!type.equals("EMAIL") && !type.equals("WEBHOOK")) {
            return ctx.error(1001, "渠道类型仅支持 EMAIL / WEBHOOK");
        }

        Object enabled = body.get("enabled");
        int enabledFlag = enabled == null ? 1 : (ChannelSupport.enabled(enabled) ? 1 : 0);
        Object config = body.get("config");

        // 作用域（S-78）：GLOBAL / PROJECT；PROJECT 必须给 projectId。GLOBAL 时把 project/work 归零。
        if (!ChannelSupport.validScope(body.get("scope"))) {
            return ctx.error(1001, "作用域仅支持 GLOBAL / PROJECT");
        }
        String scope = ChannelSupport.scope(body.get("scope"));
        Long projectId = "PROJECT".equals(scope) ? ChannelSupport.positiveLong(body.get("projectId")) : null;
        if ("PROJECT".equals(scope) && projectId == null) {
            return ctx.error(1001, "作用域为 PROJECT 时必须给 projectId");
        }
        String workType = "PROJECT".equals(scope) ? ChannelSupport.trimmedOrNull(body.get("workType")) : null;

        // 事件类别订阅（S-78）：先校验再落库——非法订阅不该留下半个渠道。
        List<String> events;
        try {
            events = ChannelSupport.parseEvents(ctx, body);
        } catch (IllegalArgumentException ex) {
            return ctx.error(1001, ex.getMessage());
        }

        String now = ctx.now();
        List<Object> params = new ArrayList<>();
        params.add(name);
        params.add(type);
        params.add(enabledFlag);
        params.add(config == null ? null : ChannelSupport.toJson(config));
        params.add(scope);
        params.add(projectId);
        params.add(workType);
        params.add(now);
        params.add(now);
        long id = ctx.db.insert(
                ctx.sql("notification.channelCreate.insert"),
                params);
        if (events != null) {
            ChannelSupport.saveRules(ctx, id, events);
        }
        return ctx.ok(Map.of("id", id));
    }
}
