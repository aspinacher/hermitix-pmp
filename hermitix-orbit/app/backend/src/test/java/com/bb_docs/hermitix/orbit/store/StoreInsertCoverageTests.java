package com.bb_docs.hermitix.orbit.store;

import com.bb_docs.hermitix.orbit.TestTemp;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.LayoutStore;
import com.bb_docs.hermitix.orbit.data.LoginProviderStore;
import com.bb_docs.hermitix.orbit.data.ProjectIterationStore;
import com.bb_docs.hermitix.orbit.data.SchemaInitializer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 三个 insert 载体（{@link LoginProviderInsert} / {@link LayoutSchemeInsert} /
 * {@link ProjectIterationInsert}）的**参数载体契约**面：accessor 往返 + 真 mapper
 * 落库回读（沿 {@code StoreMyBatisTests} 的 h2 MODE=MySQL 双轨夹具）。
 *
 * <p><b>口径实测</b>：MyBatis XML 以 {@code #{property}} 绑定参数——载体是普通 POJO
 * 且 accessor 不叫 {@code getXxx}，Reflector 走**字段直取**而非 accessor 方法，故
 * mapper 落库**覆盖不到** accessor 行；accessor 契约由「set→get 往返」用例直接钉，
 * mapper 链路由「落库→回读」用例钉（两半都不能少）。</p>
 *
 * <p>载体层只做参数搬运：必填校验/去重等业务闸在路由层（SsoRoutes / LayoutRoutes /
 * 项目域），不在此重复造闸。</p>
 *
 * @author aspinacher
 * @since 2026-11-23
 */
class StoreInsertCoverageTests {

    private static Database database;

    @BeforeAll
    static void boot() {
        Path root = TestTemp.dir("store-insert-coverage-test");
        PlatformConfig config = new PlatformConfig();
        config.databaseUrl = "jdbc:h2:" + root.resolve("store-insert.db").toString().replace('\\', '/')
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;CASE_INSENSITIVE_IDENTIFIERS=TRUE;USER=sa;PASSWORD=sa";
        database = new Database(config);
        SchemaInitializer.initialize(database, config);
    }

    @AfterAll
    static void close() {
        if (database != null) {
            database.close();
        }
    }

    private static int intOf(Object value) {
        return ((Number) value).intValue();
    }

    // ── LoginProviderInsert：accessor 往返 + 真 mapper 落库回读 ─────────

    @Test
    void loginProviderAccessorRoundTrip() {
        LoginProviderInsert row = new LoginProviderInsert();
        assertNull(row.id(), "未落库前 id 为 null（自增回填的起点）");
        row.setId(9L);
        row.setType("oauth2");
        row.setName("企业微信扫码");
        row.setEnabled(1);
        row.setOrderIndex(3);
        row.setClientId("cid-1");
        row.setClientSecret("secret-1");
        row.setAuthorizeUrl("https://login.example/authorize");
        row.setTokenUrl("https://login.example/token");
        row.setUserinfoUrl("https://login.example/userinfo");
        row.setScopes("openid profile");
        row.setLdapUrl("ldap://dir.example:389");
        row.setLdapBaseDn("dc=example,dc=com");
        row.setLdapUserDnPattern("uid={0},ou=people");
        row.setLdapAttrUsername("uid");
        row.setLdapAttrEmail("mail");
        row.setSamlIdpSsoUrl("https://idp.example/sso");
        row.setSamlIdpCert("MIID...cert");
        row.setSamlSpEntityId("hermitix-sp");
        row.setAutoCreate(1);
        row.setCreateTime("2026-11-23T08:00:00");
        row.setUpdateTime("2026-11-23T08:01:00");
        assertEquals(9L, row.id());
        assertEquals("oauth2", row.type());
        assertEquals("企业微信扫码", row.name());
        assertEquals(1, row.enabled());
        assertEquals(3, row.orderIndex());
        assertEquals("cid-1", row.clientId());
        assertEquals("secret-1", row.clientSecret());
        assertEquals("https://login.example/authorize", row.authorizeUrl());
        assertEquals("https://login.example/token", row.tokenUrl());
        assertEquals("https://login.example/userinfo", row.userinfoUrl());
        assertEquals("openid profile", row.scopes());
        assertEquals("ldap://dir.example:389", row.ldapUrl());
        assertEquals("dc=example,dc=com", row.ldapBaseDn());
        assertEquals("uid={0},ou=people", row.ldapUserDnPattern());
        assertEquals("uid", row.ldapAttrUsername());
        assertEquals("mail", row.ldapAttrEmail());
        assertEquals("https://idp.example/sso", row.samlIdpSsoUrl());
        assertEquals("MIID...cert", row.samlIdpCert());
        assertEquals("hermitix-sp", row.samlSpEntityId());
        assertEquals(1, row.autoCreate());
        assertEquals("2026-11-23T08:00:00", row.createTime());
        assertEquals("2026-11-23T08:01:00", row.updateTime());
    }

    @Test
    void loginProviderInsertRoundTripThroughMapper() {
        LoginProviderStore store = new LoginProviderStore(database);
        LoginProviderInsert row = new LoginProviderInsert();
        row.setType("oauth2");
        row.setName("探针登录方式");
        row.setEnabled(1);
        row.setOrderIndex(7);
        row.setClientId("cid-rt");
        row.setClientSecret("secret-rt");
        row.setAuthorizeUrl("https://rt.example/authorize");
        row.setTokenUrl("https://rt.example/token");
        row.setUserinfoUrl("https://rt.example/userinfo");
        row.setScopes("openid");
        row.setLdapUrl(null);
        row.setLdapBaseDn(null);
        row.setLdapUserDnPattern(null);
        row.setLdapAttrUsername(null);
        row.setLdapAttrEmail(null);
        row.setSamlIdpSsoUrl(null);
        row.setSamlIdpCert(null);
        row.setSamlSpEntityId(null);
        row.setAutoCreate(1);
        row.setCreateTime("2026-11-23T08:00:00");
        row.setUpdateTime("2026-11-23T08:00:00");
        assertNull(row.id(), "落库前 id 为 null");
        long id = store.insert(row);
        assertTrue(id > 0, "XML useGeneratedKeys/keyProperty 把自增 id 回填进载体");
        assertNotNull(row.id(), "载体对象上的 id 同步回填（Jdbc3KeyGenerator 写进同一对象）");
        assertEquals(id, row.id());

        // 全列回读（all() 带列别名；secretsById 专读两密钥列）
        Map<String, Object> read = store.all().stream()
                .filter(r -> id == ((Number) r.get("id")).longValue())
                .findFirst().orElseThrow();
        assertEquals("oauth2", read.get("type"));
        assertEquals("探针登录方式", read.get("name"));
        assertEquals(1, intOf(read.get("enabled")));
        assertEquals(7, intOf(read.get("orderIndex")));
        assertEquals("cid-rt", read.get("clientId"));
        assertEquals("https://rt.example/authorize", read.get("authorizeUrl"));
        assertEquals("https://rt.example/token", read.get("tokenUrl"));
        assertEquals("https://rt.example/userinfo", read.get("userinfoUrl"));
        assertEquals("openid", read.get("scopes"));
        assertEquals(1, intOf(read.get("autoCreate")));
        Map<String, Object> secrets = store.secretsById(id);
        assertEquals("secret-rt", secrets.get("clientSecret"), "密钥列落库并专读回");
        assertEquals("secret-rt", read.get("clientSecret"));

        // 第二行：自增继续，id 不撞
        LoginProviderInsert second = new LoginProviderInsert();
        second.setType("ldap");
        second.setName("探针 LDAP");
        second.setEnabled(0);
        second.setOrderIndex(8);
        second.setAutoCreate(0);
        second.setLdapUrl("ldap://dir2.example");
        long secondId = store.insert(second);
        assertNotEquals(id, secondId, "自增主键不重复");

        // 软删后退出 all()（is_deleted 过滤）——insert 固定写 0，软删位由 update 口维护
        store.softDelete("2026-11-23T08:30:00", secondId);
        assertTrue(store.all().stream().noneMatch(r -> secondId == ((Number) r.get("id")).longValue()),
                "软删行退出清单");
    }

    // ── LayoutSchemeInsert：构造器 + setter 双入口 + 真 store 落库回读 ──

    @Test
    void layoutSchemeAccessorRoundTrip() {
        LayoutSchemeInsert row = new LayoutSchemeInsert("code-a", "方案甲", "pc", "PLATFORM", null,
                "{\"kind\":\"probe\"}", 1, 0, "2026-11-23T08:00:00", "2026-11-23T08:00:00");
        assertNull(row.id(), "未落库前 id 为 null");
        assertEquals("code-a", row.code());
        assertEquals("方案甲", row.name());
        assertEquals("pc", row.client());
        assertEquals("PLATFORM", row.scope());
        assertNull(row.owner(), "平台档 owner 为 null");
        assertEquals("{\"kind\":\"probe\"}", row.payload());
        assertEquals(1, row.isDefault());
        assertEquals(0, row.builtin());
        assertEquals("2026-11-23T08:00:00", row.createTime());
        assertEquals("2026-11-23T08:00:00", row.updateTime());
        // setter 全覆盖（可变载体：构造后仍可改）
        row.setCode("code-b");
        row.setName("方案乙");
        row.setClient("mobile");
        row.setScope("USER");
        row.setOwner("user:7");
        row.setPayload("{}");
        row.setIsDefault(0);
        row.setBuiltin(1);
        row.setCreateTime("2026-11-23T09:00:00");
        row.setUpdateTime("2026-11-23T09:00:00");
        row.setId(123L);
        assertEquals("code-b", row.code());
        assertEquals("方案乙", row.name());
        assertEquals("mobile", row.client());
        assertEquals("USER", row.scope());
        assertEquals("user:7", row.owner());
        assertEquals("{}", row.payload());
        assertEquals(0, row.isDefault());
        assertEquals(1, row.builtin());
        assertEquals("2026-11-23T09:00:00", row.createTime());
        assertEquals("2026-11-23T09:00:00", row.updateTime());
        assertEquals(123L, row.id());
        row.setId(null);
        assertNull(row.id(), "setId(null) 可清回填值（重试落库前清理）");
    }

    @Test
    void layoutSchemeInsertRoundTripThroughStore() {
        LayoutStore store = new LayoutStore(database);
        long id = store.insert("probe-insert-cov-code", "探针布局方案", "pc", "USER", "user:7",
                "{\"kind\":\"grid\",\"regions\":2}", true, false, "2026-11-23T08:00:00");
        assertTrue(id > 0, "自增 id 回填并返回");
        Map<String, Object> read = store.byCode("probe-insert-cov-code");
        assertNotNull(read, "按 code 读回");
        assertEquals(id, ((Number) read.get("id")).longValue());
        assertEquals("探针布局方案", read.get("name"));
        assertEquals("pc", read.get("client"));
        assertEquals("USER", read.get("scope"));
        assertEquals("user:7", read.get("owner"));
        assertEquals("{\"kind\":\"grid\",\"regions\":2}", read.get("payload"));
        assertEquals(1, intOf(read.get("isDefault")));
        assertEquals(0, intOf(read.get("builtin")));
        assertNotNull(read.get("createTime"), "create_time 落库");
        assertNotNull(read.get("updateTime"), "update_time 落库");
        // byId 与 byCode 同源
        Map<String, Object> byId = store.byId(id);
        assertEquals(read.get("code"), byId.get("code"));
        assertEquals(read.get("payload"), byId.get("payload"));
    }

    // ── ProjectIterationInsert：构造器 + accessor 往返 + 真 store 落库回读 ──

    @Test
    void projectIterationAccessorRoundTrip() {
        ProjectIterationInsert row = new ProjectIterationInsert(11L, "迭代一", "ITR-1", "目标：上线",
                "2026-11-01", "2026-11-30", "PLANNED", "2026-11-23T08:00:00", "2026-11-23T08:00:00");
        assertNull(row.id(), "未落库前 id 为 null");
        assertEquals(11L, row.projectId());
        assertEquals("迭代一", row.name());
        assertEquals("ITR-1", row.code());
        assertEquals("目标：上线", row.goal());
        assertEquals("2026-11-01", row.startDate());
        assertEquals("2026-11-30", row.endDate());
        assertEquals("PLANNED", row.status());
        assertEquals("2026-11-23T08:00:00", row.createTime());
        assertEquals("2026-11-23T08:00:00", row.updateTime());
        row.setId(5L);
        row.setProjectId(12L);
        row.setName("迭代二");
        row.setCode("ITR-2");
        row.setGoal("目标：联调");
        row.setStartDate("2026-12-01");
        row.setEndDate("2026-12-31");
        row.setStatus("RUNNING");
        row.setCreateTime("2026-11-23T09:00:00");
        row.setUpdateTime("2026-11-23T09:00:00");
        assertEquals(5L, row.id());
        assertEquals(12L, row.projectId());
        assertEquals("迭代二", row.name());
        assertEquals("ITR-2", row.code());
        assertEquals("目标：联调", row.goal());
        assertEquals("2026-12-01", row.startDate());
        assertEquals("2026-12-31", row.endDate());
        assertEquals("RUNNING", row.status());
        assertEquals("2026-11-23T09:00:00", row.createTime());
        assertEquals("2026-11-23T09:00:00", row.updateTime());
    }

    @Test
    void projectIterationInsertRoundTripThroughStore() {
        ProjectIterationStore store = new ProjectIterationStore(database);
        long projectId = System.nanoTime() % 1_000_000L + 100;
        long id = store.insert(projectId, "探针迭代", "ITR-COV", "目标：覆盖率", "2026-11-01",
                "2026-11-30", "PLANNED", "2026-11-23T08:00:00");
        assertTrue(id > 0, "自增 id 回填并返回");
        List<Map<String, Object>> rows = store.listByProject(projectId);
        assertEquals(1, rows.size(), "按项目过滤回读");
        Map<String, Object> read = rows.get(0);
        assertEquals(id, ((Number) read.get("id")).longValue());
        assertEquals("探针迭代", read.get("name"));
        assertEquals("ITR-COV", read.get("code"));
        assertEquals("目标：覆盖率", read.get("goal"));
        assertNotNull(read.get("startDate"), "start_date 落库");
        assertNotNull(read.get("endDate"), "end_date 落库");
        assertEquals("PLANNED", read.get("status"));
        assertNotNull(read.get("createTime"));
        assertNotNull(read.get("updateTime"));
        // idStatus：项目隔离——别的项目号查不到本行
        assertNotNull(store.idStatus(id, projectId), "本项目内可按 id+项目命中");
        assertNull(store.idStatus(id, projectId + 1), "项目隔离：跨项目查不到");
        // 软删后退出清单
        store.softDelete(id, projectId, "2026-11-23T08:30:00");
        assertTrue(store.listByProject(projectId).isEmpty(), "软删行退出项目清单");
    }
}
