package cn.hermitix.pmp.infra;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 布局域持久化实体（QA-41 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.layout=jpa，缺省 memory；复合键 user+breakpoint）。
 */
public class LayoutEntities {

    @Entity
    public static class LayoutEntity {
        @Id
        String layoutKey;  // user|breakpoint 复合键
        // USER 是 SQL 保留字（H2 2.x 与 MySQL 8 皆然）→ 物理列名显式避让
        @Column(name = "user_name")
        String user;
        String breakpoint;
        String layoutJson;
        Instant savedAt;
    }
}
