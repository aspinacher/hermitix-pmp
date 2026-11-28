package com.bb_docs.hermitix.orbit.security;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * H-3 **操作级细分的向后兼容**：`RoleAuthorities.expand` 把 `X:manage`（含 `X:manage:project`）
 * 伞形展开成 `X:create` / `X:edit` / `X:delete`——于是只授了模块级 `manage` 的既有角色照常拥有全部写权限，
 * 而新增的细粒度权限点也能被单独授予。
 */
class RoleAuthoritiesTests {

    private static Set<String> expand(String... codes) {
        Set<String> permissions = new LinkedHashSet<>(List.of(codes));
        RoleAuthorities.expand(permissions);
        return permissions;
    }

    /** 模块级 `manage` 蕴含增 / 改 / 删，且原码保留。 */
    @Test
    void manageImpliesCreateEditDelete() {
        Set<String> permissions = expand("case:manage");
        assertTrue(permissions.contains("case:create"), "应派生出 case:create");
        assertTrue(permissions.contains("case:edit"), "应派生出 case:edit");
        assertTrue(permissions.contains("case:delete"), "应派生出 case:delete");
        assertTrue(permissions.contains("case:manage"), "原码应保留");
    }

    /** 带作用域后缀的 `X:manage:project` 展开后仍保留后缀。 */
    @Test
    void scopedManageKeepsScope() {
        Set<String> permissions = expand("board:manage:project");
        assertTrue(permissions.contains("board:create:project"));
        assertTrue(permissions.contains("board:edit:project"));
        assertTrue(permissions.contains("board:delete:project"));
    }

    /** M11 拆分前仅有 manage 的自定义角色继续拥有全部缺陷写操作及类型管理路由。 */
    @Test
    void legacyDefectManageImpliesFineGrainedPermissions() {
        Set<String> permissions = expand("defect:manage");
        assertTrue(permissions.containsAll(List.of(
                "defect:create", "defect:edit", "defect:delete",
                "defect:transition", "defect:link", "defect:attachment",
                "defect:category:manage", "defect:external:manage")));
    }

    /** 缺陷域的兼容派生不扩散为其他模块的通用隐式授权。 */
    @Test
    void defectCompatibilityDoesNotLeakToOtherModules() {
        Set<String> permissions = expand("case:manage");
        assertFalse(permissions.contains("case:transition"));
        assertFalse(permissions.contains("case:category:manage"));
    }

    /** 非 `manage` 的权限点（含 `view` / `view:project` / 已细分的码）不受影响。 */
    @Test
    void otherCodesUnaffected() {
        Set<String> permissions = expand("case:view", "defect:view:project", "case:create");
        assertTrue(permissions.contains("case:view"));
        assertTrue(permissions.contains("defect:view:project"));
        assertFalse(permissions.contains("defect:create"), "view 不该被展开");
        assertFalse(permissions.contains("case:create:project"), "无 manage 参与，不该派生 :project 变体");
    }
}
