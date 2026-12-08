package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.testing.DataFactoryService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-46：造数域 jpa 模式 H2 往返（脚本/池/领取/数据行四聚合 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.datafactory=jpa")
class DataFactoryJpaAdapterIT {

    @Autowired
    private DataFactoryJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：造数域 H2 往返（脚本/池/领取/数据行 round-trip）")
    void dataFactoryRoundTrip() throws Exception {
        var service = new DataFactoryService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // DSL 脚本
        service.createScript("DSL-J", "JPA 脚本", "GIVEN x WHEN y", "zhangqm");
        assertEquals("JPA 脚本", adapter.findScript("DSL-J").orElseThrow().name());
        // 池条目
        service.addPoolEntry("POOL-J", "K1", "V1");
        assertEquals(1, adapter.pool("POOL-J").size());
        // 领取（claim 三参：池/键/领取人）
        var claim = service.claim("POOL-J", "K1", "zhangqm");
        assertEquals(false, adapter.findClaim(claim.id()).orElseThrow().released());
        // 数据行（generateData）
        service.generateData("DR-J", "DSL-J", claim.id(), "{\"x\":1}");
        assertEquals(1, adapter.dataRows().size());
    }
}
