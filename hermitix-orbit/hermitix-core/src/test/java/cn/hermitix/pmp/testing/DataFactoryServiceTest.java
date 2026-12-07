package cn.hermitix.pmp.testing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.testing.DataFactoryService.Claim;
import cn.hermitix.pmp.testing.DataFactoryService.DataRow;
import cn.hermitix.pmp.testing.DataFactoryService.DslScript;
import cn.hermitix.pmp.testing.DataFactoryService.RejectedException;
import cn.hermitix.pmp.testing.DataFactoryService.RejectedException.Reason;
import cn.hermitix.pmp.testing.DataFactoryService.Repository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DataFactoryServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    private final InMemoryRepository repository = new InMemoryRepository();
    private DataFactoryService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, DslScript> scripts = new LinkedHashMap<>();
        private final Map<String, List<DataFactoryService.PoolEntry>> pools = new LinkedHashMap<>();
        private final Map<String, List<Claim>> claims = new LinkedHashMap<>();
        private final List<DataRow> rows = new ArrayList<>();

        @Override
        public Optional<DslScript> findScript(String code) {
            return Optional.ofNullable(scripts.get(code));
        }

        @Override
        public void putScript(DslScript script) {
            scripts.put(script.code(), script);
        }

        @Override
        public List<DataFactoryService.PoolEntry> pool(String poolCode) {
            return List.copyOf(pools.getOrDefault(poolCode, List.of()));
        }

        @Override
        public void putEntry(DataFactoryService.PoolEntry entry) {
            List<DataFactoryService.PoolEntry> list = pools.computeIfAbsent(
                    entry.poolCode(), k -> new ArrayList<>());
            list.removeIf(e -> e.key().equals(entry.key()));
            list.add(entry);
        }

        @Override
        public List<Claim> claims(String poolCode) {
            return List.copyOf(claims.getOrDefault(poolCode, List.of()));
        }

        @Override
        public Optional<Claim> findClaim(String claimId) {
            Optional<Claim> latest = Optional.empty();
            for (List<Claim> list : claims.values()) {
                for (Claim c : list) {
                    if (c.id().equals(claimId)) latest = Optional.of(c);  // 取最后一条（最新状态）
                }
            }
            return latest;
        }

        @Override
        public void putClaim(Claim claim) {
            // append-only：同 id 多条留痕（租约历史不覆盖）
            claims.computeIfAbsent(claim.poolCode(), k -> new ArrayList<>()).add(claim);
        }

        @Override
        public List<DataRow> dataRows() {
            return List.copyOf(rows);
        }

        @Override
        public void putDataRow(DataRow row) {
            rows.add(row);
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new DataFactoryService(repository, NOW);
        service.createScript("DS-1", "建账号", "create user ${name}", "zhangqm");
        service.addPoolEntry("POOL-1", "user-1", "userA");
        service.addPoolEntry("POOL-1", "user-2", "userB");
    }

    @Test
    @DisplayName("正例：脚本登记（三端共享单一定义）＋池条目录入")
    void scriptAndPool() throws Exception {
        assertTrue(repository.findScript("DS-1").isPresent());
        assertEquals(2, repository.pool("POOL-1").size());
    }

    @Test
    @DisplayName("反例：重复领取拒（KEY_ALREADY_CLAIMED——租约唯一）")
    void duplicateClaimRejected() throws Exception {
        service.claim("POOL-1", "user-1", "zhangqm");
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.claim("POOL-1", "user-1", "lisi"));
        assertEquals(Reason.KEY_ALREADY_CLAIMED, failure.reason());
    }

    @Test
    @DisplayName("正反闭环：租约可释放（释放后可重领）；已释放再释放拒")
    void claimReleaseCycle() throws Exception {
        Claim claim = service.claim("POOL-1", "user-1", "zhangqm");
        Claim released = service.release(claim.id());
        assertTrue(released.released());
        // 释放后可重领
        Claim reclaim = service.claim("POOL-1", "user-1", "lisi");
        assertFalse(reclaim.released());
        // 释放当前活跃租约（reclaim 后的）——合法
        Claim released2 = service.release(reclaim.id());
        assertTrue(released2.released());
        // 已释放（最新态）再释放拒
        RejectedException again = assertThrows(RejectedException.class,
                () -> service.release(reclaim.id()));
        assertEquals(Reason.CLAIM_ALREADY_RELEASED, again.reason());
    }

    @Test
    @DisplayName("反例：池里不存在的 key 领取拒（NOT_FOUND）")
    void claimUnknownKeyRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.claim("POOL-1", "user-99", "zhangqm"));
        assertEquals(Reason.NOT_FOUND, failure.reason());
    }

    @Test
    @DisplayName("正例：数据行锚定脚本＋租约（来源追溯）")
    void dataRowTracesSource() throws Exception {
        Claim claim = service.claim("POOL-1", "user-1", "zhangqm");
        DataRow row = service.generateData("ROW-1", "DS-1", claim.id(),
                "{\"user\":\"userA\"}");
        assertEquals("DS-1", row.scriptCode());
        assertEquals(claim.id(), row.claimId());
        assertEquals(1, service.dataRows().size());
        // 未知脚本拒
        RejectedException unknown = assertThrows(RejectedException.class,
                () -> service.generateData("ROW-2", "DS-NO", claim.id(), "{}"));
        assertEquals(Reason.NOT_FOUND, unknown.reason());
    }
}
