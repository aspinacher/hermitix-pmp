package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 更新通知渠道（`PUT .../{id}`，需 `notification:manage`）。
 *
 * <p>只更新请求体里**出现**的字段；`config` 单独约定——**缺省=保留原配置，带了（含 `{}`）=整体替换**
 * （响应里密钥已脱敏，客户端拿不到明文，回传掩码只会把真密钥覆盖成星号）。</p>
 */
public class ChannelUpdate implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("notification.channelUpdate.exists"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "渠道不存在");
        }

        Map<String, Object> body = ctx.request.body();
        List<String> sets = new ArrayList<>();
        List<Object> params = new ArrayList<>();

        if (body.containsKey("name")) {
            String name = body.get("name") == null ? null : body.get("name").toString().trim();
            if (name == null || name.isEmpty()) {
                return ctx.error(1001, "渠道名称不能为空");
            }
            if (ChannelSupport.countName(ctx, name, id) > 0) {
                return ctx.error(1005, "已存在同名通知渠道：" + name + "（换个名，或先删旧的）");
            }
            sets.add(ctx.sql("notification.channelUpdate.setName"));
            params.add(name);
        }
        if (body.containsKey("type")) {
            String type = body.get("type") == null ? null : body.get("type").toString();
            if (!"EMAIL".equals(type) && !"WEBHOOK".equals(type)) {
                return ctx.error(1001, "渠道类型仅支持 EMAIL / WEBHOOK");
            }
            sets.add(ctx.sql("notification.channelUpdate.setType"));
            params.add(type);
        }
        if (body.containsKey("enabled")) {
            sets.add(ctx.sql("notification.channelUpdate.setEnabled"));
            params.add(ChannelSupport.enabled(body.get("enabled")) ? 1 : 0);
        }
        if (body.containsKey("config")) {
            // 带该字段即整体替换（{} 表示清空）；不带则保留原值
            sets.add(ctx.sql("notification.channelUpdate.setConfig"));
            Object config = body.get("config");
            params.add(config == null ? null : ChannelSupport.toJson(config));
        }
        // 作用域三件套（S-78）当**一组**：body 里出现任一个就整体重解析并三列一起写——
        // 避免「只改 scope 却留下上一条 projectId」这种半新半旧状态。
        if (body.containsKey("scope") || body.containsKey("projectId") || body.containsKey("workType")) {
            if (!ChannelSupport.validScope(body.get("scope"))) {
                return ctx.error(1001, "作用域仅支持 GLOBAL / PROJECT");
            }
            String scope = ChannelSupport.scope(body.get("scope"));
            Long projectId = "PROJECT".equals(scope) ? ChannelSupport.positiveLong(body.get("projectId")) : null;
            if ("PROJECT".equals(scope) && projectId == null) {
                return ctx.error(1001, "作用域为 PROJECT 时必须给 projectId");
            }
            sets.add(ctx.sql("notification.channelUpdate.setScope"));
            params.add(scope);
            sets.add(ctx.sql("notification.channelUpdate.setProjectId"));
            params.add(projectId);
            sets.add(ctx.sql("notification.channelUpdate.setWorkType"));
            params.add("PROJECT".equals(scope) ? ChannelSupport.trimmedOrNull(body.get("workType")) : null);
        }

        // 事件类别订阅（S-78）：字段出现即整体替换规则行（空数组＝清空，恢复「收全部」）。
        // 先校验再写库——非法订阅不该让「渠道已更新、规则没更新」的半新半旧状态出现。
        List<String> events;
        try {
            events = ChannelSupport.parseEvents(ctx, body);
        } catch (IllegalArgumentException ex) {
            return ctx.error(1001, ex.getMessage());
        }

        sets.add(ctx.sql("notification.channelUpdate.setUpdateTime"));
        params.add(ctx.now());
        params.add(id);
        ctx.db.execute(ctx.sql("notification.channelUpdate.updateHead") + String.join(", ", sets)
                + ctx.sql("notification.channelUpdate.updateTail"), params);
        if (events != null) {
            ChannelSupport.saveRules(ctx, id, events);
        }
        return ctx.ok(Map.of("id", id));
    }
}
