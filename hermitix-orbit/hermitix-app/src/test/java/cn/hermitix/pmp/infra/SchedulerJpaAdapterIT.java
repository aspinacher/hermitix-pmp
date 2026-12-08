package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.SchedulerService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-47：调度域 jpa 模式 H2 往返（节点/报告/待办/采样/位移五面 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.scheduler=jpa")
class SchedulerJpaAdapterIT {

    @Autowired
    private SchedulerJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：调度域 H2 往返（节点/报告/待办/采样/位移 round-trip）")
    void schedulerRoundTrip() {
        // 节点注册→心跳回读
        adapter.putNode(new SchedulerService.Node("NODE-J", "http://" + "node-j" + ":8081",
                Instant.parse("2026-12-07T10:00:00Z"),
                Instant.parse("2026-12-07T10:01:00Z"), null, null));
        assertEquals("http://" + "node-j" + ":8081",
                adapter.findNode("NODE-J").orElseThrow().address());
        // 报告（复合键 taskId|seq）
        adapter.putReport(new SchedulerService.TaskReport("TASK-J", "NODE-J", 1,
                "RUNNING", "执行中", Instant.parse("2026-12-07T10:02:00Z")));
        assertEquals(1, adapter.reports("TASK-J").size());
        // 待办（种子空——jpa 模式待办为空集合法；移除幂等）
        adapter.removePendingTask("TASK-NONE");
        assertTrue(adapter.pendingTasks().isEmpty());
        // 采样＋位移
        assertFalse(adapter.samplePersisted("TASK-J"));
        adapter.putSample("TASK-J");
        assertTrue(adapter.samplePersisted("TASK-J"));
        adapter.putOffset("TASK-J", 42);
        assertEquals(42, adapter.committedOffset("TASK-J"));
    }
}
