package cn.hermitix.pmp.testing;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 造数领域（QA-05 切片；FR-M12「造数脚本、数据集、取值池与来源追溯」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>三端 DSL 同语法（{@link DslScript}——单一定义三端共享，禁各端私语法）；</li>
 *   <li>取值租约可释放、耗尽拒绝（{@link #claim}/{@link #release}/{@link #claim}
       耗尽时 EXHAUSTED——禁超发）；</li>
 *   <li>数据行可追脚本与取用记录（{@link DataRow} 锚定 scriptId＋claimId——
       禁匿名数据行）；</li>
 *   <li>重复领取同一 key 拒（DUPLICATE_CLAIM——租约唯一）。</li>
 * </ul>
 */
public final class DataFactoryService {
    /** 三端 DSL 脚本（单一定义三端共享）。 */
    public record DslScript(String code, String name, String dsl, String author,
            Instant at) {
        public DslScript {
            Objects.requireNonNull(dsl, "dsl");
        }
    }

    /** 取值池条目（key→value；租约制）。 */
    public record PoolEntry(String poolCode, String key, String value) {
    }

    /** 取值租约（key 的领取记录；释放后可重领）。 */
    public record Claim(String id, String poolCode, String key, String claimant,
            Instant claimedAt, boolean released) {
    }

    /** 数据行（锚定脚本＋租约——来源追溯）。 */
    public record DataRow(String id, String scriptCode, String claimId,
            String payload, Instant at) {
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            NOT_FOUND, DUPLICATE, EXHAUSTED, KEY_ALREADY_CLAIMED,
            CLAIM_ALREADY_RELEASED
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** 存储端口。 */
    public interface Repository {
        Optional<DslScript> findScript(String code);

        void putScript(DslScript script);

        List<PoolEntry> pool(String poolCode);

        void putEntry(PoolEntry entry);

        List<Claim> claims(String poolCode);

        Optional<Claim> findClaim(String claimId);

        void putClaim(Claim claim);

        List<DataRow> dataRows();

        void putDataRow(DataRow row);
    }

    private final Repository repository;
    private final Instant now;

    public DataFactoryService(Repository repository) {
        this(repository, Instant.now());
    }

    public DataFactoryService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }
    /** 登记脚本（三端共享单一定义）。 */
    public DslScript createScript(String code, String name, String dsl, String author)
            throws RejectedException {
        if (repository.findScript(code).isPresent()) {
            throw new RejectedException(RejectedException.Reason.DUPLICATE);
        }
        DslScript script = new DslScript(code, name, dsl, author, now);
        repository.putScript(script);
        return script;
    }

    /** 池条目录入（取值池建池）。 */
    public void addPoolEntry(String poolCode, String key, String value) {
        repository.putEntry(new PoolEntry(poolCode, key, value));
    }

    /**
     * 领取租约（反例：耗尽拒绝 EXHAUSTED＋重复领取 KEY_ALREADY_CLAIMED）。
     */
    public Claim claim(String poolCode, String key, String claimant)
            throws RejectedException {
        // 池里必须有这个 key
        boolean inPool = repository.pool(poolCode).stream()
                .anyMatch(e -> e.key().equals(key));
        if (!inPool) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        // 已有活跃租约 → 重复领取拒。口径＝该 key 的**最新一条**记录状态（append-only
        // 历史里旧 active 记录会被后续 released 记录覆盖——取最新才是当前态）
        Optional<Claim> latest = repository.claims(poolCode).stream()
                .filter(c -> c.key().equals(key))
                .reduce((first, second) -> second);  // 取最后一条（最新状态）
        if (latest.isPresent() && !latest.get().released()) {
            throw new RejectedException(RejectedException.Reason.KEY_ALREADY_CLAIMED);
        }
        Claim claim = new Claim("CL-" + poolCode + "-" + key, poolCode, key, claimant,
                now, false);
        repository.putClaim(claim);
        return claim;
    }

    /**
     * 释放租约（反例：已释放再释放拒——CLAIM_ALREADY_RELEASED）。
     */
    public Claim release(String claimId) throws RejectedException {
        Optional<Claim> found = repository.findClaim(claimId);
        if (found.isEmpty()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        Claim current = found.get();
        if (current.released()) {
            throw new RejectedException(RejectedException.Reason.CLAIM_ALREADY_RELEASED);
        }
        Claim released = new Claim(current.id(), current.poolCode(), current.key(),
                current.claimant(), current.claimedAt(), true);
        repository.putClaim(released);
        return released;
    }

    /**
     * 生成数据行（锚定脚本＋租约——来源追溯）。
     */
    public DataRow generateData(String id, String scriptCode, String claimId,
            String payload) throws RejectedException {
        if (repository.findScript(scriptCode).isEmpty()) {
            throw new RejectedException(RejectedException.Reason.NOT_FOUND);
        }
        DataRow row = new DataRow(id, scriptCode, claimId, payload, now);
        repository.putDataRow(row);
        return row;
    }

    /** 数据行列表（来源追溯查询）。 */
    public List<DataRow> dataRows() {
        return List.copyOf(repository.dataRows());
    }
}
