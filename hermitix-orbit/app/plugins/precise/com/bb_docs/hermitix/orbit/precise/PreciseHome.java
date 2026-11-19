package com.bb_docs.hermitix.orbit.precise;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 精准测试模块首页数据（`GET .../precise`，需 `precise:view`）。
 *
 * <p>模块**规划中**：先把「精准测试」这个工作类型在主导航占位，接口只回模块信息
 * （名称 / 状态 / 说明），页面据此显示「规划中」。后续做需求-代码-用例精准关联 / 变更影响面分析 /
 * 覆盖率驱动时，把它换成真实的关联与分析接口即可。</p>
 */
public class PreciseHome implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("module", "精准测试");
        result.put("status", "PLANNED");
        result.put("note", "需求-代码-用例精准关联 / 变更影响面分析 / 覆盖率驱动——功能规划中，先在当前工作类型下占位。");
        return ctx.ok(result);
    }
}
