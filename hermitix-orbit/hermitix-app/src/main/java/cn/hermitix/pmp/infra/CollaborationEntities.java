package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 协作域持久化实体（QA-33 切片：Q1 模式扩展至 QA-28 细项——
 * 启用开关 hermitix.persistence.collab=jpa，缺省 memory）。
 */
public class CollaborationEntities {

    @Entity
    public static class IterationEntity {
        @Id
        String code;
        String name;
        String stage;
        Instant at;
    }

    @Entity
    public static class BoardCardEntity {
        @Id
        String id;
        String iterationCode;
        String column;
        String title;
    }

    @Entity
    public static class WorkHourEntity {
        @Id
        String id;
        String iterationCode;
        String person;
        double hours;
    }

    @Entity
    public static class MinutesEntity {
        @Id
        String meetingCode;
        String minutesDocCode;
    }

    @Entity
    public static class StickyNoteEntity {
        @Id
        String id;
        String iterationCode;
        String content;
        boolean pinned;
        String author;
        Instant at;
    }

    @Entity
    public static class WorkReportEntity {
        @Id
        String id;
        String iterationCode;
        String person;
        String content;
        Instant at;
    }
}
