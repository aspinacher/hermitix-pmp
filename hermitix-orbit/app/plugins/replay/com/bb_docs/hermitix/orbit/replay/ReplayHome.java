package com.bb_docs.hermitix.orbit.replay;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 流量回放模块首页数据（`GET .../replay`，需 `replay:view`）。
 *
 * <p>模块**规划中**：先把「流量回放测试」这个工作类型在主导航占位，接口只回模块信息
 * （名称 / 状态 / 说明），页面据此显示「规划中」。后续做录制 / 回放 / 结果比对时，
 * 把它换成真实的回放任务列表接口即可。</p>
 */
public class ReplayHome implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("module", "流量回放");
        result.put("status", "PLANNED");
        result.put("note", "线上流量录制 / 回放 / 结果比对——功能规划中，先在当前工作类型下占位。");
        return ctx.ok(result);
    }
}
