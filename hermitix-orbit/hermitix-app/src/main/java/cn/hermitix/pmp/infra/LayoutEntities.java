package cn.hermitix.pmp.infra;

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
        String user;
        String breakpoint;
        String layoutJson;
        Instant savedAt;
    }
}
