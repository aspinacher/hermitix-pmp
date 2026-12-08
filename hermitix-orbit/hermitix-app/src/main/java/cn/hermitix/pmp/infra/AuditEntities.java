package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 审计域持久化实体（QA-38 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.audit=jpa，缺省 memory；跨域共享仓）。
 */
public class AuditEntities {

    @Entity
    public static class AuditEntryEntity {
        @Id
        String id;
        String operator;
        String objectType;
        String objectCode;
        String beforeValue;
        String afterValue;
        Instant at;
    }
}
