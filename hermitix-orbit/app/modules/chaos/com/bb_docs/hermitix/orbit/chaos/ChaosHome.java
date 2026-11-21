package com.bb_docs.hermitix.orbit.chaos;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 混沌测试模块首页数据（`GET .../chaos`，需 `chaos:view`）。
 *
 * <p>模块**规划中**：先把「混沌测试」这个工作类型在主导航占位，接口只回模块信息
 * （名称 / 状态 / 说明），页面据此显示「规划中」。后续做故障注入 / 演练编排 / 稳态校验时，
 * 把它换成真实的演练列表接口即可。</p>
 */
public class ChaosHome implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("module", "混沌演练");
        result.put("status", "PLANNED");
        result.put("note", "故障注入 / 演练编排 / 稳态校验——功能规划中，先在当前工作类型下占位。");
        return ctx.ok(result);
    }
}
