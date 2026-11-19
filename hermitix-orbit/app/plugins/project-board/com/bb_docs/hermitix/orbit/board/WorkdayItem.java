package com.bb_docs.hermitix.orbit.board;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.Arrays;
import java.util.Map;

/**
 * 删除一条工作日覆盖（`DELETE .../workdays/{date}`，`schedule:manage`）——把该日期恢复成默认规则。
 */
public class WorkdayItem implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        String date = ctx.request.pathVar("date");
        if (date == null || date.isEmpty()) {
            return ctx.error(1001, "缺少日期");
        }
        int removed = ctx.db.execute(ctx.sql("project-board.workday.delete"), Arrays.asList(date));
        return ctx.ok(Map.of("deleted", removed));
    }
}
