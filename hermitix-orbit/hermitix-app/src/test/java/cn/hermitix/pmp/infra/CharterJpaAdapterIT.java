package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/**
 * Q1-P1 基础设施切片验证：jpa 模式（hermitix.persistence.charter=jpa）下
 * Charter 域走 H2 文件库；IR-13 可重复初始化＝数据落盘可复现。
 *
 * <p>隔离口径：专用测试属性（H2 内存库 + create-drop）——不污染缺省配置；
 * 领域行为与内存模式一致（同端口双实现），断言只对领域语义不对存储实现。
 */
@SpringBootTest(properties = {
        "hermitix.persistence.charter=jpa",
        "spring.datasource.url=jdbc:h2:mem:q1p1;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
})
@TestPropertySource(properties = "spring.autoconfigure.exclude=")
class CharterJpaAdapterIT {

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Test
    @DisplayName("jpa 模式：CharterJpaAdapter 装配为 Repository 实现")
    void jpaAdapterWired() {
        var adapter = context.getBean(cn.hermitix.pmp.infra.CharterJpaAdapter.class);
        assertTrue(adapter instanceof cn.hermitix.pmp.mgmt.CharterService.Repository);
    }

    @Test
    @DisplayName("jpa 模式：同端口双实现——领域行为与内存模式一致（H2 往返）")
    void h2RoundTrip() throws Exception {
        var adapter = context.getBean(cn.hermitix.pmp.infra.CharterJpaAdapter.class);
        var service = new cn.hermitix.pmp.mgmt.CharterService(adapter,
                java.time.Instant.parse("2026-12-07T10:00:00Z"));
        var charter = service.create("CH-JPA", "JPA 示范", "zhangqm");
        assertEquals("CH-JPA", charter.code());
        service.transition("CH-JPA",
                cn.hermitix.pmp.mgmt.CharterService.CharterStatus.ACTIVATED);
        // H2 往返：重新读出（数据已落库）
        assertTrue(adapter.findCharter("CH-JPA").isPresent());
        assertEquals(cn.hermitix.pmp.mgmt.CharterService.CharterStatus.ACTIVATED,
                adapter.findCharter("CH-JPA").orElseThrow().status());
        assertFalse(adapter.findCharter("CH-NO").isPresent());
    }
}
