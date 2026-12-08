package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.SchedulerService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface NodeJpaRepository extends JpaRepository<SchedulerEntities.NodeEntity, String> {
}

interface TaskReportJpaRepository extends JpaRepository<SchedulerEntities.TaskReportEntity, String> {

    List<SchedulerEntities.TaskReportEntity> findByTaskId(String taskId);
}

interface PendingTaskJpaRepository extends JpaRepository<SchedulerEntities.PendingTaskEntity, String> {
}

interface SampleJpaRepository extends JpaRepository<SchedulerEntities.SampleEntity, String> {
}

interface OffsetJpaRepository extends JpaRepository<SchedulerEntities.OffsetEntity, String> {
}

/**
 * QA-47：调度域 JPA 适配器（Q1 模式扩展；五聚合）。
 * 启用开关：hermitix.persistence.scheduler=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.scheduler", havingValue = "jpa")
public class SchedulerJpaAdapter implements SchedulerService.Repository {

    private final NodeJpaRepository nodes;
    private final TaskReportJpaRepository reports;
    private final PendingTaskJpaRepository pending;
    private final SampleJpaRepository samples;
    private final OffsetJpaRepository offsets;

    public SchedulerJpaAdapter(NodeJpaRepository nodes,
            TaskReportJpaRepository reports, PendingTaskJpaRepository pending,
            SampleJpaRepository samples, OffsetJpaRepository offsets) {
        this.nodes = nodes;
        this.reports = reports;
        this.pending = pending;
        this.samples = samples;
        this.offsets = offsets;
    }

    @Override
    public Optional<SchedulerService.Node> findNode(String nodeId) {
        return nodes.findById(nodeId).map(e -> new SchedulerService.Node(
                e.id, e.address, e.registeredAt, e.lastHeartbeat, e.leaseUntil,
                e.currentTask));
    }

    @Override
    public void putNode(SchedulerService.Node node) {
        SchedulerEntities.NodeEntity e = new SchedulerEntities.NodeEntity();
        e.id = node.id();
        e.address = node.address();
        e.registeredAt = node.registeredAt();
        e.lastHeartbeat = node.lastHeartbeat();
        e.leaseUntil = node.leaseUntil();
        e.currentTask = node.currentTask();
        nodes.save(e);
    }

    @Override
    public List<SchedulerService.TaskReport> reports(String taskId) {
        return reports.findByTaskId(taskId).stream()
                .map(e -> new SchedulerService.TaskReport(e.taskId, e.nodeId, e.seq,
                        e.state, e.detail, e.at))
                .toList();
    }

    @Override
    public void putReport(SchedulerService.TaskReport report) {
        SchedulerEntities.TaskReportEntity e = new SchedulerEntities.TaskReportEntity();
        e.reportKey = report.taskId() + "|" + report.seq();
        e.taskId = report.taskId();
        e.nodeId = report.nodeId();
        e.seq = report.seq();
        e.state = report.state();
        e.detail = report.detail();
        e.at = report.at();
        reports.save(e);
    }

    @Override
    public List<String> pendingTasks() {
        return pending.findAll().stream().map(e -> e.taskId).toList();
    }

    @Override
    public void removePendingTask(String taskId) {
        pending.deleteById(taskId);
    }

    @Override
    public boolean samplePersisted(String taskId) {
        return samples.existsById(taskId);
    }

    @Override
    public void putSample(String taskId) {
        SchedulerEntities.SampleEntity e = new SchedulerEntities.SampleEntity();
        e.taskId = taskId;
        samples.save(e);
    }

    @Override
    public int committedOffset(String taskId) {
        return offsets.findById(taskId).map(e -> e.offset).orElse(0);
    }

    @Override
    public void putOffset(String taskId, int offset) {
        SchedulerEntities.OffsetEntity e = new SchedulerEntities.OffsetEntity();
        e.taskId = taskId;
        e.offset = offset;
        offsets.save(e);
    }
}
