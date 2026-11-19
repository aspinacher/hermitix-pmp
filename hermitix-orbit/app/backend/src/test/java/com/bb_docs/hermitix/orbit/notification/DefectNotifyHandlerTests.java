package com.bb_docs.hermitix.orbit.notification;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 缺陷通知的**成文**（`defect.changed` → 推送文案）。
 *
 * <p>文案是最终到人眼里的东西，且是两条事件路径（新建 / 流转）合并成一句的唯一点，
 * 故把「有无标题 / 有无处理人 / 事件类型」的组合钉住。</p>
 *
 * @author aspinacher
 * @since 2026-10-12
 */
class DefectNotifyHandlerTests {

    @Test
    void transitionedReadsFromToAndAssignee() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "TRANSITIONED");
        payload.put("fromStatus", "NEW");
        payload.put("status", "FIXED");
        payload.put("defectId", 12);
        payload.put("title", "登录返回 500");
        payload.put("assignee", "bob");
        assertEquals("[缺陷] NEW -> FIXED #12 登录返回 500（处理人 bob）",
                DefectNotifyHandler.compose(payload));
    }

    @Test
    void createdOmitsAssigneeWhenAbsent() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "CREATED");
        payload.put("status", "NEW");
        payload.put("defectId", 7);
        payload.put("title", "按钮无响应");
        assertEquals("[缺陷] 新建 · NEW #7 按钮无响应", DefectNotifyHandler.compose(payload));
    }

    @Test
    void assignedNamesTheOwnerWithoutRepeatingStatus() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "ASSIGNED");
        payload.put("defectId", 12);
        payload.put("title", "登录返回 500");
        payload.put("assignee", "bob");
        assertEquals("[缺陷] 指派给 bob #12 登录返回 500", DefectNotifyHandler.compose(payload));
    }

    @Test
    void assignedFallsBackWhenOwnerNameMissing() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("eventType", "ASSIGNED");
        payload.put("defectId", 12);
        assertEquals("[缺陷] 指派给 某人 #12", DefectNotifyHandler.compose(payload));
    }

    @Test
    void emptyPayloadStillProducesALine() {
        // 异常/裁剪载荷不能崩：null 一律穿过（不抛异常），便于订阅方排障
        assertEquals("[缺陷] 新建 · null #null", DefectNotifyHandler.compose(new LinkedHashMap<>()));
    }
}
