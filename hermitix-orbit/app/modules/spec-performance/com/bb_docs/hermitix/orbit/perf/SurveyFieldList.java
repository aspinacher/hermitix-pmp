package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.ObjectMapper;

/**
 * 调研项注册表·合并视图（S-109，27 册 §3.3：GET .../survey/fields，需 scenario:view）。
 *
 * <p>返回「项目 ∪ 平台」合并视图：项目覆盖行按 field_key 覆盖平台默认行。
 * <b>首开幂等种子</b>：项目侧无任何项时，从内置默认项（27 册 §四 15 项）种入项目行；
 * sys_config perf.survey.fields 覆盖路径随余片接入。</p>
 *
 * <p>写权限分层（27 册 L226）：平台默认项（project_id=0）仅平台管理员可改——
 * 由 SurveyFieldSave 按操作者身份分流；本 handler 只读。</p>
 */
public class SurveyFieldList implements ApiHandler {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public Object handle(ScriptContext ctx) {
        long projectId = ctx.requireProjectId();
        String workType = ctx.requireWorkType();

        // **首开幂等种子**：项目侧（project_id=本项目）无任何项 → 种入
        long owned = countProjectFields(ctx, projectId);
        if (owned == 0) {
            seedProjectFields(ctx, projectId);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("fields", ctx.db.list(
                ctx.sql("spec-performance.surveyField.listMerged"),
                Arrays.asList(projectId, projectId)));
        return ctx.ok(result);
    }

    private static long countProjectFields(ScriptContext ctx, long projectId) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.surveyField.countProject"),
                Arrays.asList(projectId));
        return row == null ? 0 : PerfSupport.asLong(row.get("cnt"));
    }

    /** 首开种子：sys_config perf.survey.fields（JSON 数组）优先，回落内置默认（27 册 §四 15 项）。 */
    private static void seedProjectFields(ScriptContext ctx, long projectId) {
        String now = ctx.now();
        List<Map<String, Object>> fields = seedFromConfig(ctx);
        for (Map<String, Object> f : fields) {
            ctx.db.insert(ctx.sql("spec-performance.surveyField.insert"),
                    Arrays.asList(projectId,
                            PerfSupport.text(f.get("fieldKey"), ""),
                            PerfSupport.text(f.get("label"), ""),
                            PerfSupport.text(f.get("section"), ""),
                            PerfSupport.text(f.get("type"), "text"),
                            f.get("optionsJson"),
                            f.get("hint"),
                            f.get("placeholder"),
                            PerfSupport.asInt(f.get("required")),
                            PerfSupport.asInt(f.get("orderIndex")),
                            1, now, now));
        }
    }

    /** sys_config 覆盖种子：perf.survey.fields JSON 数组（缺/坏回落 null → 调用方用内置默认）。 */
    private static List<Map<String, Object>> seedFromConfig(ScriptContext ctx) {
        String custom = PerfSupport.configText(ctx, "perf.survey.fields", null);
        if (custom == null || custom.isBlank()) {
            return defaultFields();
        }
        try {
            List<Map<String, Object>> parsed = JSON.readValue(custom, List.class);
            return parsed == null || parsed.isEmpty() ? defaultFields() : parsed;
        } catch (RuntimeException e) {
            return defaultFields();
        }
    }

    /** 内置默认项（27 册 §四 全 15 项；hint 为出厂默认，页面可改）。 */
    static List<Map<String, Object>> defaultFields() {
        List<Map<String, Object>> list = new ArrayList<>();
        int order = 0;
        list.add(field("业务范围", "target_system", "被测系统", "text", "被压系统的名称与版本", null, null, 0, order++));
        list.add(field("业务范围", "biz_scenarios", "业务场景", "table", "逐条列「场景名 / 交易 / 占业务比」", null, null, 0, order++));
        list.add(field("业务范围", "activity_list", "关键交易", "table", "主要交易及其预期占比（合计 100%）", null, null, 0, order++));
        list.add(field("性能目标", "target_tps", "目标 TPS", "text", "各交易的目标吞吐，如「登录 500 / 转账 200」", null, null, 0, order++));
        list.add(field("性能目标", "target_rt", "目标响应时间", "text", "平均 / 90 / 95 分位目标，如「平均 ≤200ms，95% ≤500ms」", null, null, 0, order++));
        list.add(field("性能目标", "concurrency", "目标并发", "number", "峰值并发用户数", null, null, 0, order++));
        list.add(field("性能目标", "run_duration", "运行时长", "text", "单次压测计划跑多久（如 30 分钟）", null, null, 0, order++));
        list.add(field("性能目标", "strategy", "测试目的", "multiselect", "基准 / 负载 / 容量 / 稳定性 / 浪涌…（候选取项目策略字典 S-100）", null, null, 0, order++));
        list.add(field("数据量", "data_volume", "数据量/增速", "text", "生产数据规模与日增，如「订单表 2 亿，日增 50 万」", null, null, 0, order++));
        list.add(field("数据量", "data_ratio", "数据分布", "text", "冷热比 / 单用户资产量等影响压测的分布特征", null, null, 0, order++));
        list.add(field("环境约束", "sys_arch", "系统架构", "text", "应用 / 中间件 / 库的部署形态与关键组件", null, null, 0, order++));
        list.add(field("环境约束", "env_diff", "环境差异", "text", "测试环境与生产的差异（缩比 / 缺失组件）", null, null, 0, order++));
        list.add(field("环境约束", "monitor_scope", "监控范围", "multiselect", "需采集的被测系统指标（CPU / 内存 / GC / 错误日志…）", null, null, 0, order++));
        list.add(field("关联需求", "requirement_ref", "关联需求", "text", "关联的需求编号 / 条目（S-66 枢纽，可空）", null, null, 0, order++));
        list.add(field("其它", "remark", "备注", "textarea", "特殊约束、前提假设", null, null, 0, order++));
        return list;
    }

    private static Map<String, Object> field(String section, String key, String label, String type,
                                             String hint, String optionsJson, String placeholder,
                                             int required, int orderIndex) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("fieldKey", key);
        m.put("label", label);
        m.put("section", section);
        m.put("type", type);
        m.put("optionsJson", optionsJson);
        m.put("hint", hint);
        m.put("placeholder", placeholder);
        m.put("required", required);
        m.put("orderIndex", orderIndex);
        return m;
    }
}
