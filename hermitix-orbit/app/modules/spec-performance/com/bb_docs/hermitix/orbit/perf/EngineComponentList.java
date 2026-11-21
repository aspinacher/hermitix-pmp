package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **引擎组件清单**（S-273-P1，33 册 §二：{@code GET /api/v1/perf-engines/components}，需 {@code engine:view}）。
 *
 * <p>回「本引擎 ∪ 平台共享」合并视图：请求 {@code engineCode} 的组件 + {@code engine_code=''}
 * 的平台共享组件（33 册 §二「引擎 = 组件模板清单」——组件关系 {@code requires} 是**拓扑边**，
 * P2 部署方案推导按它排序，本接口只出清单）。</p>
 *
 * <p>平台共享行（{@code engineCode=''}）在合并视图里原样带出，前端按它标「平台共享」——
 * 改写这类行走 {@link EngineComponentSave} 里的 {@code requireAdmin()} 分层（照 SurveyFieldList
 * 「合并视图只读、写按行归属分流」的分工）。</p>
 */
public class EngineComponentList implements ApiHandler {

    @Override
    public Object handle(ScriptContext ctx) {
        // S-273-P2：统一关系配置页按 domain+unitCode 取（开放词汇——PERF/MOCK/任意新域）；
        // 旧 engineCode 参数兼容保留（引擎页第三页签继续用）。
        String domain = ctx.request.param("domain");
        String unitCode = ctx.request.param("unitCode");
        String engineCode = ctx.request.param("engineCode");
        if (domain == null || domain.trim().isEmpty()) {
            domain = "PERF";
        }
        if (unitCode == null || unitCode.trim().isEmpty()) {
            // 兼容：engineCode 即 PERF 域的 unit_code（小写，S-222 口径）
            unitCode = engineCode == null ? "" : engineCode.trim().toLowerCase(Locale.ROOT);
        } else {
            unitCode = unitCode.trim().toLowerCase(Locale.ROOT);
        }
        // 合并视图 = 本单元 ∪ 平台共享（unit_code=''）；语句按 domain+unit 过滤（P2 泛化口径）
        // 【S-304】列重塑落地前，休眠语句仍按现有 engine_code 列过滤，只有 1 个占位符——
        //   传参必须与占位符一致（DataAccess 按下标顺序绑定，多传会抛错 → 500）。
        //   domain 维度待 domain_code/unit_code 列重塑（33 册 §九.1）落地后并入 SQL 与参数。
        List<Map<String, Object>> rows = ctx.db.list(
                ctx.sql("spec-performance.engineComponent.listByUnit"), List.of(unitCode));
        return ctx.ok(rows);
    }
}
