package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.plugin.TaskScheduler;
import com.bb_docs.hermitix.orbit.router.Router;
import org.quartz.CronExpression;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 定时任务的**管理路由**（平台内核）：查看各插件声明的定时任务、「立即跑一遍」（忽略 cron），
 * 以及 **cron 实时预览**（S-44）。
 *
 * <p>真正的到点触发由内核 {@link TaskScheduler} 的守护心跳驱动；这里的「立即跑」用于应急与验证
 * （内核锚定 ADMIN 角色判定，**不引用任何权限码**——与其它内核管理接口同口径）。</p>
 *
 * <p><b>cron 预览</b>：`GET /api/v1/system/scheduler/next-runs?cron=&lt;expr&gt;` → `{valid, next:[…5]}`
 * （非法则 `{valid:false, error}`）。它是**纯计算**（Quartz `CronExpression`，与 {@link TaskScheduler}
 * 同一套六段表达式），不读任何数据，故**登录即可**（不像另两条限 ADMIN）——填 cron 的表单四处都用得上
 * （如计划详情），写错当场红字，不再「静默返 false」。</p>
 */
public final class SchedulerRoutes {

    private SchedulerRoutes() {
    }

    public static void register(Router router, TaskScheduler scheduler) {
        router.add("GET", "/api/v1/system/scheduler", (ctx -> {
            ctx.requireAdmin();
            return ctx.ok(scheduler.tasks());
        }));
        router.add("POST", "/api/v1/system/scheduler/run", (ctx -> {
            ctx.requireAdmin();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("ran", scheduler.runAll());
            return ctx.ok(result);
        }));
        router.add("GET", "/api/v1/system/scheduler/next-runs",
                (ctx -> ctx.ok(nextRuns(ctx.request.param("cron")))));
    }

    /**
     * 解析一个 Quartz cron 表达式，给出**接下来 5 次**触发时刻。
     *
     * <p>非法 / 空表达式回 `{valid:false, error}`——调用方据此即时提示，而不是等保存后静默失败。</p>
     */
    static Map<String, Object> nextRuns(String cron) {
        Map<String, Object> result = new LinkedHashMap<>();
        if (cron == null || cron.trim().isEmpty()) {
            result.put("valid", false);
            result.put("error", "表达式为空");
            return result;
        }
        try {
            CronExpression expression = new CronExpression(cron.trim());
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
            List<String> next = new ArrayList<>();
            Date cursor = new Date();
            for (int i = 0; i < 5; i++) {
                cursor = expression.getNextValidTimeAfter(cursor);
                if (cursor == null) {
                    break;
                }
                next.add(format.format(cursor));
            }
            result.put("valid", true);
            result.put("next", next);
        } catch (ParseException ex) {
            result.put("valid", false);
            result.put("error", ex.getMessage());
        }
        return result;
    }
}
