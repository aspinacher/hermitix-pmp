package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 工作空间公共工具的**纯逻辑**（{@link TenancySupport}）：标识 slug 化、数字解析，以及
 * **项目写权限判定**（ADMIN 或项目 MAINTAINER 才可，其余 403）——权限判定是安全边界，值得钉住。
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class TenancySupportTests {

    private static ScriptContext withRoles(List<String> roles) {
        ScriptContext ctx = new ScriptContext((DataAccess) null);
        Map<String, Object> user = new LinkedHashMap<>();
        user.put("roles", roles);
        ctx.user = user;
        return ctx;
    }

    private static ScriptContext projectAs(String role) {
        ScriptContext ctx = new ScriptContext((DataAccess) null);
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("role", role);
        ctx.project = project;
        return ctx;
    }

    @Test
    void slugifyLowersAndReplacesNonAlnum() {
        assertEquals("pay-service", TenancySupport.slugify("Pay Service"));
        assertEquals("a-b", TenancySupport.slugify("  A__B  "));
        assertEquals("123", TenancySupport.slugify("123"));
        assertEquals("", TenancySupport.slugify("!!!"));
    }

    @Test
    void asLongParsesNumbersAndNumericStrings() {
        assertEquals(5L, TenancySupport.asLong(5));
        assertEquals(-2L, TenancySupport.asLong("-2"));
        assertEquals(0L, TenancySupport.asLong("x"));
        assertEquals(0L, TenancySupport.asLong(null));
    }

    @Test
    void isAdminChecksAdminRole() {
        assertTrue(TenancySupport.isAdmin(withRoles(List.of("ADMIN"))));
        assertFalse(TenancySupport.isAdmin(withRoles(List.of("TESTER"))));
        assertFalse(TenancySupport.isAdmin(new ScriptContext((DataAccess) null)), "无用户不是管理员");
    }

    @Test
    void requireProjectManageAllowsAdminOrMaintainerOnly() {
        assertDoesNotThrow(() -> TenancySupport.requireProjectManage(withRoles(List.of("ADMIN"))));
        assertDoesNotThrow(() -> TenancySupport.requireProjectManage(projectAs("MAINTAINER")));
        assertThrows(ApiException.class, () -> TenancySupport.requireProjectManage(projectAs("CONTRIBUTOR")));
        assertThrows(ApiException.class, () -> TenancySupport.requireProjectManage(projectAs("VIEWER")));
        assertThrows(ApiException.class, () -> TenancySupport.requireProjectManage(withRoles(List.of("TESTER"))),
                "无项目上下文时非管理员应被拒");
    }

    @Test
    void defaultProjectRolesAreTheThreeBuiltins() {
        assertEquals(List.of("MAINTAINER", "CONTRIBUTOR", "VIEWER"), TenancySupport.DEFAULT_PROJECT_ROLES);
    }
}
