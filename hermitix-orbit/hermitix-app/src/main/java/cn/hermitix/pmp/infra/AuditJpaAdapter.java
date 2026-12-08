package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.AuditService;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface AuditEntryJpaRepository extends JpaRepository<AuditEntities.AuditEntryEntity, String> {

    List<AuditEntities.AuditEntryEntity> findByObjectTypeAndObjectCode(String objectType,
            String objectCode);
}

/**
 * QA-38：审计域 JPA 适配器（Q1 模式扩展；跨域共享仓——四消费点同源）。
 * 启用开关：hermitix.persistence.audit=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.audit", havingValue = "jpa")
public class AuditJpaAdapter implements AuditService.Repository {

    private final AuditEntryJpaRepository entries;

    public AuditJpaAdapter(AuditEntryJpaRepository entries) {
        this.entries = entries;
    }

    @Override
    public List<AuditService.AuditEntry> entries() {
        return entries.findAll().stream()
                .map(e -> new AuditService.AuditEntry(e.id, e.operator, e.objectType,
                        e.objectCode, e.beforeValue, e.afterValue, e.at))
                .toList();
    }

    @Override
    public void put(AuditService.AuditEntry entry) {
        AuditEntities.AuditEntryEntity e = new AuditEntities.AuditEntryEntity();
        e.id = entry.id();
        e.operator = entry.operator();
        e.objectType = entry.objectType();
        e.objectCode = entry.objectCode();
        e.beforeValue = entry.beforeValue();
        e.afterValue = entry.afterValue();
        e.at = entry.at();
        entries.save(e);
    }

    @Override
    public int purgeByObject(String objectType, String objectCode) {
        var found = entries.findByObjectTypeAndObjectCode(objectType, objectCode);
        entries.deleteAll(found);
        return found.size();
    }
}
