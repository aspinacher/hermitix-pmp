package com.bb_docs.hermitix.orbit.notification;

import com.bb_docs.hermitix.orbit.notify.NotifyKit;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.EventHandler;

import java.util.List;
import java.util.Map;

/**
 * 压测**执行完成** → 两个出口：**站内**（`me_message`，经 {@link NotifyKit}）与**外发渠道**（S-206 第四批）。
 *
 * <p>性能插件在**结果回传**（`ExecutionReportSave`）时广播该事件；载荷的 `operator` 是**发起执行的人**
 * （不是回传调用方——那是执行机）。本处理器把类别归出（{@link NotifyEvents}：只有 DONE / FAILED / SUCCESS
 * 算 `execution.finished`）后分发给两个出口——站内只对**认得出的执行人**投（{@link NotifyKit} 是唯一写入方，
 * S-79 红线）；外发走 {@link ChannelSupport#deliverChannels}，**与收件人无关**（认不出执行人也不影响渠道订阅）。</p>
 *
 * <p>站内不发的情形：认不出的人（用户名对不上 `sys_user`）／自己回传自己的执行。</p>
 */
public class ExecutionNotifyHandler implements EventHandler {

    @Override
    public void handle(ScriptContext ctx) {
        Map<String, Object> payload = ctx.payload == null ? Map.of() : ctx.payload;
        String category = NotifyEvents.categoryOf(ctx.event, payload);
        if (!"execution.finished".equals(category)) {
            return; // 领取 / 进度 / 停止等非「完成」事件：两个出口都不投
        }
        String message = compose(payload);
        // 外发先于收件人判定：渠道订阅的是**事件类别**，认不出执行人 / 自己回传自己，都不影响渠道投递
        ChannelSupport.deliverChannels(ctx, category, message, payload);
        long recipientId = userIdOf(ctx, payload.get("operator"));
        if (recipientId <= 0) {
            return; // 认不出执行人（用户名对不上用户表）：不发站内
        }
        Object actor = ctx.user == null ? null : ctx.user.get("userId");
        if (actor instanceof Number && ((Number) actor).longValue() == recipientId) {
            return; // 自己发起、自己回传：不发给自己
        }
        NotifyKit.send(ctx, recipientId, category, "压测完成", message, "execution",
                payload.get("executionId"), payload.get("projectId"),
                payload.get("workType") == null ? null : payload.get("workType").toString());
    }

    /** 执行人用户名 → 用户 id（空 / 认不出＝0）。 */
    private static long userIdOf(ScriptContext ctx, Object username) {
        if (username == null || username.toString().isEmpty()) {
            return 0L;
        }
        Map<String, Object> row = new com.bb_docs.hermitix.orbit.data.UserStore(ctx.db.database())
                .idByUsername(username.toString());
        Object id = row == null ? null : row.get("id");
        return id instanceof Number ? ((Number) id).longValue() : 0L;
    }

    /** 成文：`[执行] 场景「登录压测」 DONE · 错误率 0.5% · 平均 RT 42ms · 样本 12000`。 */
    static String compose(Map<String, Object> payload) {
        String scenario = str(payload.get("scenarioName"));
        String status = str(payload.get("status"));
        StringBuilder sb = new StringBuilder("[执行] ");
        sb.append(scenario == null ? "压测" : "场景「" + scenario + "」");
        sb.append(status == null ? " 完成" : " " + status);
        Double errorRate = dbl(payload.get("errorRate"));
        if (errorRate != null) {
            sb.append(" · 错误率 ").append(num(errorRate * 100)).append('%');
        }
        Double avgRt = dbl(payload.get("avgRt"));
        if (avgRt != null) {
            sb.append(" · 平均 RT ").append(num(avgRt)).append("ms");
        }
        Double avgTps = dbl(payload.get("avgTps"));
        if (avgTps != null) {
            sb.append(" · 平均 TPS ").append(num(avgTps));
        }
        Long total = lng(payload.get("totalSamples"));
        if (total != null) {
            sb.append(" · 样本 ").append(total);
        }
        return sb.toString();
    }

    private static String str(Object value) {
        return value == null || value.toString().isEmpty() ? null : value.toString();
    }

    private static Double dbl(Object value) {
        return value instanceof Number ? ((Number) value).doubleValue() : null;
    }

    private static Long lng(Object value) {
        return value instanceof Number ? ((Number) value).longValue() : null;
    }

    /** 数值成文：整值不留 `.0`，带小数保留两位（够读即可）。 */
    private static String num(double value) {
        double rounded = Math.round(value * 100) / 100.0;
        String text = String.valueOf(rounded);
        return text.endsWith(".0") ? text.substring(0, text.length() - 2) : text;
    }
}
