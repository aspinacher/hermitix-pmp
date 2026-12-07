package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.SchedulerService.Node;
import cn.hermitix.pmp.testing.SchedulerService.RejectedException;
import cn.hermitix.pmp.testing.SchedulerService.RejectedException.Reason;
import cn.hermitix.pmp.testing.SchedulerService.Repository;
import cn.hermitix.pmp.testing.SchedulerService.TaskReport;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SchedulerServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private SchedulerService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Node> nodes = new LinkedHashMap<>();
        private final Map<String, List<TaskReport>> reports = new LinkedHashMap<>();
        private final List<String> pending = new ArrayList<>(List.of("TASK-1", "TASK-2"));
        private final List<String> samples = new ArrayList<>();
        private final Map<String, Integer> offsets = new LinkedHashMap<>();

        @Override
        public Optional<Node> findNode(String nodeId) {
            return Optional.ofNullable(nodes.get(nodeId));
        }

        @Override
        public void putNode(Node node) {
            nodes.put(node.id(), node);
        }

        @Override
        public List<TaskReport> reports(String taskId) {
            return List.copyOf(reports.getOrDefault(taskId, List.of()));
        }

        @Override
        public void putReport(TaskReport report) {
            reports.computeIfAbsent(report.taskId(), k -> new ArrayList<>()).add(report);
        }

        @Override
        public List<String> pendingTasks() {
            return List.copyOf(pending);
        }

        @Override
        public void removePendingTask(String taskId) {
            pending.remove(taskId);
        }

        @Override
        public boolean samplePersisted(String taskId) {
            return samples.contains(taskId);
        }

        @Override
        public void putSample(String taskId) {
            samples.add(taskId);
        }

        @Override
        public int committedOffset(String taskId) {
            return offsets.getOrDefault(taskId, 0);
        }

        @Override
        public void putOffset(String taskId, int offset) {
            offsets.put(taskId, offset);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new SchedulerService(repository, Instant.parse("2026-12-07T10:00:00Z"));
        service.register("NODE-1", "10.0.0.1");
        service.heartbeat("NODE-1");
    }

    @Test
    @DisplayName("反例：未就绪节点拒接任务（未心跳即 NOT_READY）")
    void notReadyRejected() throws Exception {
        service.register("NODE-2", "10.0.0.2");  // 未心跳
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.claim("NODE-2", "TASK-1"));
        assertEquals(Reason.NOT_READY, failure.reason());
    }

    @Test
    @DisplayName("正例：心跳续租→领取成功；重复领取同任务拒（LEASE_HELD）")
    void claimFlow() throws Exception {
        Node claimed = service.claim("NODE-1", "TASK-1");
        assertEquals("TASK-1", claimed.currentTask());
        assertFalse(repository.pendingTasks().contains("TASK-1"));
        // 另一节点再领同任务拒
        service.register("NODE-3", "10.0.0.3");
        service.heartbeat("NODE-3");
        RejectedException held = assertThrows(RejectedException.class,
                () -> service.claim("NODE-3", "TASK-1"));
        assertEquals(Reason.LEASE_HELD, held.reason());
    }

    @Test
    @DisplayName("反例：租约到期拒接（心跳后 30s 不再续→NOT_READY）")
    void leaseExpiryRejected() throws Exception {
        // 用未来的服务时钟验证：NODE-1 心跳在 10:00:00，租约到 10:00:30
        SchedulerService later = new SchedulerService(repository,
                Instant.parse("2026-12-07T10:01:00Z"));
        RejectedException failure = assertThrows(RejectedException.class,
                () -> later.claim("NODE-1", "TASK-2"));
        assertEquals(Reason.NOT_READY, failure.reason());
    }

    @Test
    @DisplayName("反例：乱序回执不覆盖较新状态（seq 只前进；重复 seq 幂等返回原结果）")
    void staleReportIgnored() throws Exception {
        TaskReport first = service.progress("TASK-1", "NODE-1", 1, "RUNNING", "50%");
        assertEquals(1, first.seq());
        // 乱序回执（seq=0 旧状态）不覆盖
        TaskReport stale = service.progress("TASK-1", "NODE-1", 0, "QUEUED", "0%");
        assertEquals(1, stale.seq());  // 返回最新（seq=1）
        assertEquals("RUNNING", stale.state());
        assertEquals(1, repository.reports("TASK-1").size());  // 未产生新记录
        // 重复 seq 幂等
        TaskReport dup = service.progress("TASK-1", "NODE-1", 1, "RUNNING", "50%");
        assertEquals(1, repository.reports("TASK-1").size());
        // 正常前进
        TaskReport next = service.progress("TASK-1", "NODE-1", 2, "DONE", "100%");
        assertEquals(2, next.seq());
    }

    @Test
    @DisplayName("反例：样本未落库禁提交位点（OFFSET_NEEDS_SAMPLE——位点只前进）")
    void offsetRequiresSample() throws Exception {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.commitOffset("TASK-1", 10));
        assertEquals(Reason.OFFSET_NEEDS_SAMPLE, failure.reason());
        // 样本落库后提交成功；位点只前进
        service.persistSample("TASK-1");
        assertEquals(10, service.commitOffset("TASK-1", 10));
        assertEquals(10, service.commitOffset("TASK-1", 5));  // 回退拒——返回现值
    }
}
