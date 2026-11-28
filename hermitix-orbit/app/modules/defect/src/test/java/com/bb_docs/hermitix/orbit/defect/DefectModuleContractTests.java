package com.bb_docs.hermitix.orbit.defect;

import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 独立 defect 插件的清单、处理器、权限与 DDL 契约。 */
class DefectModuleContractTests {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> TABLES = Set.of(
            "m11_defect", "m11_defect_transition", "m11_defect_link", "m11_defect_attachment",
            "m11_defect_category", "m11_defect_external_config", "m11_defect_external");
    private static final Set<String> PERMISSIONS = Set.of(
            "defect:view", "defect:manage", "defect:create", "defect:edit", "defect:delete",
            "defect:view:project", "defect:transition", "defect:link", "defect:attachment",
            "defect:category:manage", "defect:external:manage");

    @Test
    void manifestDeclares28AuthorizedApisWithLoadableHandlers() throws Exception {
        Map<String, Object> manifest = manifest();
        List<Map<String, Object>> apis = list(manifest.get("api"));
        assertEquals(28, apis.size());
        Set<String> declared = list(manifest.get("permissions")).stream()
                .map(item -> String.valueOf(item.get("code"))).collect(Collectors.toSet());
        assertEquals(PERMISSIONS, declared);

        Set<String> operations = new HashSet<>();
        for (Map<String, Object> api : apis) {
            String permission = String.valueOf(api.get("permission"));
            assertTrue(declared.contains(permission), "API 权限未声明：" + api);
            String handler = String.valueOf(api.get("handler"));
            Class<?> type = Class.forName(handler);
            assertTrue(ApiHandler.class.isAssignableFrom(type), "不是 ApiHandler：" + handler);
            assertTrue(type.getDeclaredConstructor() != null, "缺少无参构造器：" + handler);
            operations.add(api.get("method") + " " + api.get("path"));
        }
        assertEquals(28, operations.size(), "API method + path 不得重复");
        assertTrue(operations.contains("POST /api/v1/projects/{projectSlug}/{workType}/cases/{id}/defects"));
        assertTrue(operations.contains("POST /api/v1/projects/{projectSlug}/{workType}/requirements/{id}/defects"));
        assertTrue(operations.contains(
                "POST /api/v1/projects/{projectSlug}/{workType}/defects/{id}/transition"));
        assertTrue(operations.contains(
                "GET /api/v1/projects/{projectSlug}/{workType}/defects/{id}/transitions"));
    }

    @Test
    void permissionsAndFrontendRoutesKeepCompatibilityMapping() throws Exception {
        Map<String, Object> manifest = manifest();
        List<Map<String, Object>> permissions = list(manifest.get("permissions"));
        Set<String> fineGrained = Set.of("defect:transition", "defect:link", "defect:attachment",
                "defect:category:manage", "defect:external:manage");
        for (Map<String, Object> permission : permissions) {
            String code = String.valueOf(permission.get("code"));
            if (fineGrained.contains(code)) {
                assertEquals("BUTTON", permission.get("type"), code);
                assertEquals("defect:view", permission.get("parent"), code);
            }
        }
        Map<String, List<String>> grants = (Map<String, List<String>>) manifest.get("roleGrants");
        assertEquals(Set.of("defect:view", "defect:view:project"), Set.copyOf(grants.get("VIEWER")));
        for (String role : List.of("CONTRIBUTOR", "MAINTAINER")) {
            assertTrue(grants.get(role).containsAll(fineGrained), role + " 缺少细粒度授权");
        }

        Map<String, Map<String, Object>> routes = manifest.get("frontend") == null ? Map.of()
                : list(((Map<String, Object>) manifest.get("frontend")).get("routes")).stream()
                .collect(Collectors.toMap(item -> String.valueOf(item.get("key")), item -> item));
        assertEquals(Set.of("defect.list", "defect.detail", "defect.categories", "defect.stats"), routes.keySet());
        assertEquals("/defects/stats", routes.get("defect.stats").get("path"));
        assertEquals("缺陷统计", routes.get("defect.stats").get("title"));
        assertEquals("defect:view", routes.get("defect.stats").get("permission"));
        assertEquals("defect:category:manage", routes.get("defect.categories").get("permission"));
    }

    @Test
    void ddlHasExactlySevenM11TablesAndRuntimeSqlHasNoLegacyTableReference() throws Exception {
        String ddl = Files.readString(Path.of("app/modules/defect/db/migration/V1__defect_init.sql"));
        Matcher matcher = Pattern.compile("(?i)create\\s+table\\s+if\\s+not\\s+exists\\s+([a-z0-9_]+)")
                .matcher(ddl);
        Set<String> tables = new HashSet<>();
        while (matcher.find()) {
            tables.add(matcher.group(1).toLowerCase());
        }
        assertEquals(TABLES, tables);

        String sql = Files.readString(Path.of("app/modules/defect/sql/defect/defect.sql"));
        Pattern legacy = Pattern.compile("(?i)\\b(?:from|join|into|update|table(?:\\s+if\\s+not\\s+exists)?)\\s+"
                + "(?:defect|defect_transition|defect_link|defect_attachment|defect_category|"
                + "defect_external_config|defect_external)\\b");
        assertFalse(legacy.matcher(ddl).find(), "DDL 仍引用旧表");
        assertFalse(legacy.matcher(sql).find(), "运行期 SQL 仍引用旧表");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> manifest() throws Exception {
        return JSON.readValue(Files.readString(Path.of("app/modules/defect/module.json")), Map.class);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(Object value) {
        return (List<Map<String, Object>>) value;
    }
}
