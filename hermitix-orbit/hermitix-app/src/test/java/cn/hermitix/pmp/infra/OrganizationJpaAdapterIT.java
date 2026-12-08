package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.org.OrganizationService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/** Q1-P2：org 域 jpa 模式验证（装配＋H2 往返）。 */
@SpringBootTest(properties = {
        "hermitix.persistence.org=jpa",
        "spring.datasource.url=jdbc:h2:mem:q1p2;DB_CLOSE_DELAY=-1",
        "spring.jpa.hibernate.ddl-auto=create-drop",
})
@TestPropertySource(properties = "spring.autoconfigure.exclude=")
class OrganizationJpaAdapterIT {

    @Autowired
    private org.springframework.context.ApplicationContext context;

    @Test
    @DisplayName("jpa 模式：OrganizationJpaAdapter 装配为 Repository 实现")
    void jpaAdapterWired() {
        var adapter = context.getBean(OrganizationJpaAdapter.class);
        assertTrue(adapter instanceof OrganizationService.Repository);
    }

    @Test
    @DisplayName("jpa 模式：org 域 H2 往返（org/project/member 三表）")
    void h2RoundTrip() throws Exception {
        var adapter = context.getBean(OrganizationJpaAdapter.class);
        var service = new OrganizationService(adapter, new OrganizationService.MemberRolePort() {
            @Override
            public void onMemberAdded(String p, String u, String r) { }
            @Override
            public void onMemberRemoved(String p, String u) { }
        }, Instant.parse("2026-12-07T10:00:00Z"));
        // 建项目前先建组织（ORG_NOT_FOUND 前置——jpa 模式无内存种子数据）
        adapter.addOrganization(new OrganizationService.Organization("hop", "JPA 示范组织"));
        service.createProject("hop", "PRJ-JPA", "JPA 示范项目", "zhangqm");
        assertTrue(adapter.findProject("PRJ-JPA").isPresent());
        assertEquals(1, service.projects("zhangqm", null).size());
        service.addMember("PRJ-JPA", "lisi", "qa-member");
        assertEquals(2, service.members("PRJ-JPA").size());
    }
}
