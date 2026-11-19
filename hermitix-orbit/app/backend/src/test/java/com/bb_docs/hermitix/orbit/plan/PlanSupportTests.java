package com.bb_docs.hermitix.orbit.plan;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 计划公共小工具（{@link PlanSupport}）的纯函数：布尔归一化、关联用例 数组↔逗号串、排期缺省。
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class PlanSupportTests {

    @Test
    void truthyVariants() {
        assertTrue(PlanSupport.truthy(true));
        assertFalse(PlanSupport.truthy(false));
        assertTrue(PlanSupport.truthy(1));
        assertFalse(PlanSupport.truthy(0));
        assertTrue(PlanSupport.truthy("TRUE"));
        assertTrue(PlanSupport.truthy("1"));
        assertFalse(PlanSupport.truthy("yes"));
        assertFalse(PlanSupport.truthy(null));
    }

    @Test
    void joinCaseIdsFromListAndScalar() {
        assertEquals("1,2,3", PlanSupport.joinCaseIds(List.of(1, 2, 3)));
        assertEquals("5", PlanSupport.joinCaseIds(5));
        assertNull(PlanSupport.joinCaseIds(null));
    }

    @Test
    void decorateSplitsCaseIdsIntoArrayAndCount() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("caseIds", " 1, 2 ,3 ");
        PlanSupport.decorate(row);
        assertEquals(List.of(1L, 2L, 3L), row.get("caseIds"));
        assertEquals(3, row.get("caseCount"));

        Map<String, Object> empty = new LinkedHashMap<>();
        PlanSupport.decorate(empty);
        assertEquals(List.of(), empty.get("caseIds"));
        assertEquals(0, empty.get("caseCount"));
    }

    @Test
    void fillScheduleDefaultsStartFromCreateTimeAndEndPlusSevenDays() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("createTime", "2026-10-01 09:00:00");
        PlanSupport.fillSchedule(row);
        assertEquals("2026-10-01", row.get("startDate"));
        assertEquals("2026-10-08", row.get("endDate"));
    }

    @Test
    void fillScheduleKeepsExplicitDates() {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("startDate", "2026-01-01");
        row.put("endDate", "2026-01-31");
        PlanSupport.fillSchedule(row);
        assertEquals("2026-01-01", row.get("startDate"));
        assertEquals("2026-01-31", row.get("endDate"));

        // 只给 start 没给 end → end = start + 7 天
        Map<String, Object> partial = new LinkedHashMap<>();
        partial.put("startDate", "2026-03-01");
        PlanSupport.fillSchedule(partial);
        assertEquals("2026-03-08", partial.get("endDate"));
    }

    @Test
    void fillScheduleWithoutCreateTimeStillProducesDates() {
        Map<String, Object> row = new LinkedHashMap<>();
        PlanSupport.fillSchedule(row);
        assertNotNull(row.get("startDate"));
        assertNotNull(row.get("endDate"));
    }
}
