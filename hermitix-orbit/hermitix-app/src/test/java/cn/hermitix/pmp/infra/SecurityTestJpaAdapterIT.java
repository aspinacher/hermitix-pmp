package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;

import cn.hermitix.pmp.testing.SecurityTestService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-50：安全测试域 jpa 模式 H2 往返（用例版本/运行/证据三聚合 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.sectest=jpa")
class SecurityTestJpaAdapterIT {

    @Autowired
    private SecurityTestJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：安全测试域 H2 往返（版本/运行/证据 round-trip）")
    void securityRoundTrip() throws Exception {
        var service = new SecurityTestService(adapter,
                Instant.parse("2026-12-07T10:00:00Z"));
        // 用例版本（复合键 code|version）
        service.saveCase("SEC-J", "API", "sql-inject probe", "zhangqm");
        assertEquals(1, adapter.latestVersion("SEC-J"));
        assertEquals("sql-inject probe", adapter.findCase("SEC-J", 1).orElseThrow().script());
        // 运行
        service.run("RUN-J", "SEC-J", "API", "FAILED", "发现注入点");
        assertEquals("发现注入点", adapter.findRun("RUN-J").orElseThrow().finding());
        // 证据
        service.attach("EV-J", "RUN-J", "evidence.log", "s3://sec/ev-j");
        assertEquals(1, adapter.evidences("RUN-J").size());
    }
}
