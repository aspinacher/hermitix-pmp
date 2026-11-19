package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.SqlCatalog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * **工作类型取值集**（S-86 P0 数据化）：真源 = sys_work_type 表；
 * ProjectResolver.WORK_TYPES 常量降级为**兜底默认**（表 / 库不可用时仍能解析，方案 §三）。
 *
 * <p>**幂等种子**放在读路径（照 PerfTestPurposeHandler 先例）：表从未有过任何行才种内置八项
 * ——内置清单与 host-entries.json 的 type:* 元数据同源（本表的 name / icon / entry_path
 * 即切换器与类型节点的数据）。P0 验收口径：**零行为变更**（8 值不变、菜单不变）。
 * enabled=0 的类型不出现也不可选；工作类型**增删语义**（S-5 / S-144）归口本表，P0 只做读。</p>
 *
 * @author aspinacher
 * @since 2026-11-12
 */
public final class WorkTypes {

    private WorkTypes() {
    }

    /** 内置八项（与 ProjectResolver.WORK_TYPES 逐字一致 + host-entries type:* 的元数据）。 */
    private static final List<Map<String, Object>> BUILTINS = List.of(
            of("functional", "功能测试", "ExperimentOutlined", "/cases", 0),
            of("performance", "性能测试", "ThunderboltOutlined", "/perf", 1),
            of("automation", "自动化测试", "CodeOutlined", "/scripts", 2),
            of("security", "安全测试", "SafetyOutlined", "/seccases", 3),
            of("frontend", "前端测试", "BgColorsOutlined", "/fecases", 4),
            of("chaos", "混沌测试", "AimOutlined", "/chaos", 5),
            of("replay", "流量回放", "HistoryOutlined", "/replay", 6),
            of("precise", "精准测试", "AimOutlined", "/precise", 7));

    private static Map<String, Object> of(String code, String name, String icon, String entryPath, int order) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("code", code);
        map.put("name", name);
        map.put("icon", icon);
        map.put("category", "TEST");
        map.put("entryPath", entryPath);
        map.put("orderIndex", order);
        map.put("enabled", 1);
        return map;
    }

    /** 幂等种子：表从未有过任何行才种内置八项（计数**含禁用行**——清空是管理员的有意行为，S-203 同判据）。 */
    public static void ensureSeeded(DataAccess db) {
        Map<String, Object> row = db.one(SqlCatalog.sql("sys.workType.countAll"), List.of());
        if (row != null && ((Number) row.get("c")).intValue() > 0) {
            return;
        }
        for (Map<String, Object> builtin : BUILTINS) {
            db.execute(SqlCatalog.sql("sys.workType.insert"),
                    Arrays.asList(builtin.get("code"), builtin.get("name"), builtin.get("icon"),
                            builtin.get("category"), builtin.get("entryPath"),
                            builtin.get("orderIndex"), builtin.get("enabled")));
        }
    }

    /** 启用中的类型（按 order_index）；表不可用返回 null（调用方回落内置）。 */
    public static List<Map<String, Object>> list(DataAccess db) {
        try {
            ensureSeeded(db);
            return db.list(SqlCatalog.sql("sys.workType.listEnabled"), List.of());
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    /** 工作类型是否可用（存在且 enabled）：真源查表；**表不可用返回 null**（调用方回落内置常量）。 */
    public static Boolean isEnabled(DataAccess db, String code) {
        try {
            return db.one(SqlCatalog.sql("sys.workType.enabledByCode"), Arrays.asList(code)) != null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    /** 兜底清单（表不可用时的内置八项，形状与表行一致）。 */
    public static List<Map<String, Object>> fallback() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : BUILTINS) {
            if (((Number) row.get("enabled")).intValue() == 1) {
                out.add(row);
            }
        }
        return out;
    }
}
