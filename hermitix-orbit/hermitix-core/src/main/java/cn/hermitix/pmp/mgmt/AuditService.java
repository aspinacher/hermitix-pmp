package cn.hermitix.pmp.mgmt;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 审计领域（QA-08 切片；FR-M03「记录人员触发的关键状态变更，按权限查询和按合法范围清理」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>操作者、对象、前后值、时间可追（{@link AuditEntry} 五元组齐备——禁缺项留痕）；</li>
 *   <li>审计只增不删（append-only——清理只能经 {@link #purge} 合法范围闸门）；</li>
 *   <li>非法清理范围拒绝（{@link #purge}：终态对象禁清、范围越界拒——PURGE_OUT_OF_SCOPE）；</li>
 *   <li>审计与事件投递不混写（本服务只写审计仓——不投递事件，投递归通知域）。</li>
 * </ul>
 */
public final class AuditService {
    /** 审计条目（操作者×对象×前后值×时间——五元组齐备）。 */
    public record AuditEntry(String id, String operator, String objectType,
            String objectCode, String beforeValue, String afterValue, Instant at) {
        public AuditEntry {
            Objects.requireNonNull(operator, "operator");
            Objects.requireNonNull(objectType, "objectType");
            Objects.requireNonNull(objectCode, "objectCode");
            Objects.requireNonNull(afterValue, "afterValue");
        }
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, PURGE_OUT_OF_SCOPE
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public RejectedException(Reason reason, String detail) {
            super(detail == null ? reason.name() : detail);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** 存储端口（append-only；purge 由端口实现按范围删）。 */
    public interface Repository {
        List<AuditEntry> entries();

        void put(AuditEntry entry);

        /** 按对象清理（合法范围内）；返回清理条数。 */
        int purgeByObject(String objectType, String objectCode);
    }

    private final Repository repository;
    private final Instant now;

    public AuditService(Repository repository) {
        this(repository, Instant.now());
    }

    public AuditService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }

    /**
     * 留痕（五元组齐备；记录前后值——beforeValue 可空表示新建）。
     */
    public AuditEntry record(String id, String operator, String objectType,
            String objectCode, String beforeValue, String afterValue) {
        AuditEntry entry = new AuditEntry(id, operator, objectType, objectCode,
                beforeValue, afterValue, now);
        repository.put(entry);
        return entry;
    }

    /** 查询（按对象；审计与业务读同权限——调用方鉴权后进入）。 */
    public List<AuditEntry> entriesFor(String objectType, String objectCode) {
        return repository.entries().stream()
                .filter(e -> e.objectType().equals(objectType)
                        && e.objectCode().equals(objectCode))
                .toList();
    }

    /** 全量查询。 */
    public List<AuditEntry> entries() {
        return List.copyOf(repository.entries());
    }

    /**
     * 清理（反例：非法清理范围拒绝——对象类型白名单外的禁清）。
     *
     * <p>合法范围口径：仅 DEMO 类对象可清（演示数据）；业务对象（REQUIREMENT/CASE/
     * CHARTER/RELEASE 等）禁清——审计历史是合规证据。
     */
    public int purge(String objectType, String objectCode) throws RejectedException {
        if (!objectType.startsWith("DEMO_")) {
            throw new RejectedException(RejectedException.Reason.PURGE_OUT_OF_SCOPE,
                    "非法清理范围：" + objectType + " 是业务对象，审计历史禁清");
        }
        return repository.purgeByObject(objectType, objectCode);
    }
}
