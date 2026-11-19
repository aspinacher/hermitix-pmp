package com.bb_docs.hermitix.orbit.web;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * OpenAPI 导出（{@link OpenApiDoc}）的纯逻辑：路径聚合、匿名 vs 需权限的 security、路径变量 → path 参数、
 * operationId 稳定。
 *
 * @author aspinacher
 * @since 2026-10-14
 */
class OpenApiDocTests {

    private static Map<String, Object> route(String method, String path, String source, Object permission,
                                             boolean anonymous) {
        Map<String, Object> route = new LinkedHashMap<>();
        route.put("method", method);
        route.put("path", path);
        route.put("source", source);
        route.put("permission", permission);
        route.put("anonymous", anonymous);
        return route;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> operation(Map<String, Object> doc, String path, String method) {
        Map<String, Object> paths = (Map<String, Object>) doc.get("paths");
        return (Map<String, Object>) ((Map<String, Object>) paths.get(path)).get(method);
    }

    @Test
    void buildsOpenApiSkeleton() {
        Map<String, Object> doc = OpenApiDoc.build(List.of(
                route("GET", "/api/v1/defects", "defect", null, false),
                route("POST", "/api/v1/projects/{projectSlug}/{workType}/defects", "defect", "defect:manage", false),
                route("GET", "/health", "kernel", null, true)));

        assertEquals("3.0.3", doc.get("openapi"));
        assertTrue(((Map<?, ?>) doc.get("paths")).containsKey("/api/v1/defects"));
        assertTrue(doc.containsKey("components"));
    }

    @Test
    void securityReflectsAnonymity() {
        Map<String, Object> doc = OpenApiDoc.build(List.of(
                route("GET", "/api/v1/defects", "defect", "defect:view", false),
                route("GET", "/health", "kernel", null, true)));
        assertEquals(List.of(Map.of("bearerAuth", List.of())), operation(doc, "/api/v1/defects", "get").get("security"));
        assertEquals(List.of(), operation(doc, "/health", "get").get("security"));
    }

    @Test
    void pathVariablesBecomePathParameters() {
        Map<String, Object> doc = OpenApiDoc.build(List.of(
                route("POST", "/api/v1/projects/{projectSlug}/{workType}/defects", "defect", "defect:manage", false)));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> parameters =
                (List<Map<String, Object>>) operation(doc, "/api/v1/projects/{projectSlug}/{workType}/defects", "post")
                        .get("parameters");
        assertEquals(2, parameters.size());
        assertEquals("projectSlug", parameters.get(0).get("name"));
        assertEquals("path", parameters.get(0).get("in"));
        assertEquals(true, parameters.get(0).get("required"));
    }

    @Test
    void operationIdIsStableAndSanitized() {
        assertEquals("get_api_v1_defects", OpenApiDoc.operationId("get", "/api/v1/defects"));
        assertFalse(OpenApiDoc.operationId("get", "/api/v1/projects/{projectSlug}/x").contains("{"));
    }

    @Test
    void responsesIncludeAuthCodesForProtectedRoutes() {
        Map<String, Object> doc = OpenApiDoc.build(List.of(
                route("GET", "/api/v1/defects", "defect", "defect:view", false),
                route("GET", "/health", "kernel", null, true)));
        @SuppressWarnings("unchecked")
        Map<String, Object> protectedResponses =
                (Map<String, Object>) operation(doc, "/api/v1/defects", "get").get("responses");
        assertTrue(protectedResponses.containsKey("401"));
        assertTrue(protectedResponses.containsKey("403"));
        @SuppressWarnings("unchecked")
        Map<String, Object> publicResponses =
                (Map<String, Object>) operation(doc, "/health", "get").get("responses");
        assertFalse(publicResponses.containsKey("401"));
    }
}
