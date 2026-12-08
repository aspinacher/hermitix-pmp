package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.release.StubService;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-43：挡板域 jpa 模式 H2 往返（实例/规则集原子替换 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.stub=jpa")
class StubJpaAdapterIT {

    @Autowired
    private StubJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：挡板域 H2 往返（实例/规则集原子替换 round-trip）")
    void stubRoundTrip() throws Exception {
        var service = new StubService(adapter, Instant.parse("2026-12-07T10:00:00Z"));
        // 挡板创建→回读
        service.register("STUB-J", "JPA 挡板", "zhangqm");
        assertEquals("JPA 挡板", adapter.findStub("STUB-J").orElseThrow().name());
        // 规则集原子替换→回读
        service.hotLoad("STUB-J", List.of(
                new StubService.MatchRule("MR-1", "PAY", "amount>1000", "OK"),
                new StubService.MatchRule("MR-2", "REFUND", "always", "OK")));
        assertEquals(2, adapter.rules("STUB-J").size());
        // 二次替换（覆盖——原子口径）
        service.hotLoad("STUB-J", List.of(
                new StubService.MatchRule("MR-3", "PAY", "always", "OK")));
        assertEquals(1, adapter.rules("STUB-J").size());
        assertEquals("MR-3", adapter.rules("STUB-J").get(0).id());
    }
}
