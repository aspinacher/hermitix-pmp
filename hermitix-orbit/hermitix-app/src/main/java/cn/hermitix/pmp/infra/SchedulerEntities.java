package cn.hermitix.pmp.infra;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 调度域持久化实体（QA-47 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.scheduler=jpa，缺省 memory；五聚合）。
 */
public class SchedulerEntities {

    @Entity
    public static class NodeEntity {
        @Id
        String id;
        String address;
        Instant registeredAt;
        Instant lastHeartbeat;
        Instant leaseUntil;
        String currentTask;
    }

    @Entity
    public static class TaskReportEntity {
        @Id
        String reportKey;  // taskId|seq 复合键
        String taskId;
        String nodeId;
        int seq;
        String state;
        String detail;
        Instant at;
    }

    @Entity
    public static class PendingTaskEntity {
        @Id
        String taskId;
    }

    @Entity
    public static class SampleEntity {
        @Id
        String taskId;
    }

    @Entity
    public static class OffsetEntity {
        @Id
        String taskId;
        // OFFSET 是 SQL 保留字（H2 2.x 与 MySQL 8 皆然）→ 物理列名显式避让
        @Column(name = "offset_value")
        int offset;
    }
}
