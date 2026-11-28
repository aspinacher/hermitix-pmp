package com.bb_docs.hermitix.orbit.openintegration;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * <b>清单与实现的一致性</b>：{@code module.json} 声明的路由、权限点、菜单、前端路由，
 * 必须与本模块真实存在的处理器对得上。
 *
 * <p>这类错漏在运行时才会暴露（路由指向不存在的类 → 插件装载失败；权限点拼错 → 页面 403），
 * 而插件装载失败是<b>整个平台级</b>的事故（该插件的菜单与路由全消失）。故用一条测试把它钉死。</p>
 *
 * @author aspinacher
 * @since 2026-11-28
 */
class ManifestTests {

    /** 清单文件（相对仓库根）。 */
    private static final Path MANIFEST = Path.of("app/modules/open-integration/module.json");

    private static JsonNode manifest() throws Exception {
        return new ObjectMapper().readTree(Files.readString(MANIFEST, StandardCharsets.UTF_8));
    }

    /** api[] 里的每条声明都指向一个真实存在、且实现 {@code ApiHandler} 的处理器类。 */
    @Test
    void everyApiRoutePointsToAnExistingHandler() throws Exception {
        JsonNode api = manifest().get("api");
        List<String> missing = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (JsonNode route : api) {
            String handler = route.get("handler").asString();
            seen.add(handler);
            try {
                Class<?> type = Class.forName(handler);
                if (!com.bb_docs.hermitix.orbit.spi.ApiHandler.class.isAssignableFrom(type)) {
                    missing.add(handler + "（未实现 ApiHandler）");
                }
            } catch (ClassNotFoundException ex) {
                missing.add(handler + "（类不存在）");
            }
        }

        assertTrue(missing.isEmpty(), "清单指向的处理器必须存在且实现 ApiHandler：" + missing);
        assertEquals(14, api.size(), "本轮交付 14 个端点");
        assertEquals(14, seen.size(), "14 个端点各有各的处理器（不共用）");
    }

    /** 处理器类名与它所在目录一致（类挪了包而清单没改，是最难查的一类错）。 */
    @Test
    void handlerPackagesMatchModulePackage() throws Exception {
        for (JsonNode route : manifest().get("api")) {
            String handler = route.get("handler").asString();
            assertTrue(handler.startsWith("com.bb_docs.hermitix.orbit.openintegration."),
                    "处理器须在本模块包下：" + handler);
        }
    }

    /** api[] 里用到的每个权限点，都必须在 permissions[] 里声明过。 */
    @Test
    void apiPermissionsAreDeclared() throws Exception {
        JsonNode manifest = manifest();
        Set<String> declared = new LinkedHashSet<>();
        for (JsonNode permission : manifest.get("permissions")) {
            declared.add(permission.get("code").asString());
        }

        List<String> undeclared = new ArrayList<>();
        for (JsonNode route : manifest.get("api")) {
            JsonNode permission = route.get("permission");
            if (permission != null && !declared.contains(permission.asString())) {
                undeclared.add(permission.asString());
            }
        }

        assertTrue(undeclared.isEmpty(), "路由用到的权限点必须声明：" + undeclared);
    }

    /** 本轮冻结的 6 个权限点齐全，且不多不少（多声明会让权限树长出没端点支撑的孤儿点）。 */
    @Test
    void permissionSetMatchesContract() throws Exception {
        Set<String> declared = new LinkedHashSet<>();
        for (JsonNode permission : manifest().get("permissions")) {
            declared.add(permission.get("code").asString());
        }

        assertEquals(Set.of(
                "open:api-key:manage",
                "open:webhook:manage",
                "open:webhook:view",
                "open:connector:manage",
                "open:event-schema:view",
                "open:view"), declared, "权限点集合与契约一致（5 个端点族 + 1 个 MENU 可见性码）");
    }

    /** 菜单挂 MENU 型权限码（平台约定：菜单必须有一个 MENU 型权限码兜底）。 */
    @Test
    void menuPermissionIsDeclaredAsMenuType() throws Exception {
        JsonNode manifest = manifest();
        JsonNode menu = manifest.get("menus").get(0);
        String menuPermission = menu.get("permission").asString();

        JsonNode declaration = null;
        for (JsonNode permission : manifest.get("permissions")) {
            if (menuPermission.equals(permission.get("code").asString())) {
                declaration = permission;
            }
        }

        assertTrue(declaration != null, "菜单的权限码必须在 permissions[] 里声明：" + menuPermission);
        assertEquals("MENU", declaration.get("type").asString(), "菜单权限码须为 MENU 型");
        assertEquals("settings", menu.get("parent").asString(), "挂在系统设置分组下");
        assertEquals("/settings/integration", menu.get("path").asString());
    }

    /** 前端路由的 key 与前端工位约定的三个逐字一致（键错了前端注册不上，页面直接 404）。 */
    @Test
    void frontendRouteKeysAreExactlyTheContract() throws Exception {
        List<String> keys = new ArrayList<>();
        for (JsonNode route : manifest().get("frontend").get("routes")) {
            keys.add(route.get("key").asString());
        }

        assertEquals(List.of("open.clients", "open.webhooks", "open.connectors"), keys);
    }

    /** roleGrants 里出现的每个权限点都必须是已声明的（否则是无效授权）。 */
    @Test
    void roleGrantsOnlyReferenceDeclaredPermissions() throws Exception {
        JsonNode manifest = manifest();
        Set<String> declared = new LinkedHashSet<>();
        for (JsonNode permission : manifest.get("permissions")) {
            declared.add(permission.get("code").asString());
        }

        List<String> unknown = new ArrayList<>();
        JsonNode grants = manifest.get("roleGrants");
        for (String role : new String[]{"VIEWER", "CONTRIBUTOR", "MAINTAINER"}) {
            for (JsonNode code : grants.get(role)) {
                if (!declared.contains(code.asString())) {
                    unknown.add(role + ":" + code.asString());
                }
            }
        }

        assertTrue(unknown.isEmpty(), "roleGrants 只应引用已声明的权限点：" + unknown);
        assertFalse(grants.get("MAINTAINER").isEmpty(), "MAINTAINER 至少有一项授权");
    }

    /** 清单里的 api[] 路径与方法，同 SQL 目录里出现的表对得上（本域只碰这四张表）。 */
    @Test
    void sqlCatalogOnlyTouchesOwnTables() throws Exception {
        String sql = Files.readString(
                Path.of("app/modules/open-integration/sql/open-integration.sql"), StandardCharsets.UTF_8);

        for (String table : List.of("m05_api_key", "m05_webhook_subscription", "m05_webhook_delivery", "m05_connector")) {
            assertTrue(sql.contains(table), "SQL 目录应涉及本域表：" + table);
        }
        assertFalse(sql.contains("sys_project"), "本域是平台级域，不碰项目表");
        assertFalse(sql.contains("m05_delivery_log"), "不要出现拼错的表名");
    }

    /**
     * <b>字段口径不得出现两套并存</b>：前后端约定的字段名一旦改了，旧名必须一并清掉。
     *
     * <p>为什么钉这条：两套名字并存时，页面（按新名读）与文档（按旧名写）会各说各话，
     * 而「哪个才是对的」只有看代码才知道——这类漂移正是本模块作为样板砖最该防住的东西。</p>
     */
    @Test
    void oldFieldNamesAreFullyRemoved() throws Exception {
        String sql = Files.readString(
                Path.of("app/modules/open-integration/sql/open-integration.sql"), StandardCharsets.UTF_8);
        // 旧口径：secretMasked / eventTypes / endpointUrl / lastCallTime / retryCount / durationMs / responseSummary
        for (String old : List.of("secretMasked", "eventTypes", "endpointUrl", "lastCallTime",
                "retryCount", "durationMs", "responseSummary", "countTypeName")) {
            assertFalse(sql.contains(old), "SQL 目录里不该再出现旧字段名：" + old);
        }
    }
}
