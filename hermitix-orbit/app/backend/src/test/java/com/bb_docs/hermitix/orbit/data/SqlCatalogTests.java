package com.bb_docs.hermitix.orbit.data;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * SQL 目录的**来源跟踪与热加载重建**（{@link SqlCatalog#resetExcept}）：内核目录保留、插件目录整批清掉——
 * 这正是「插件热加载不再因 SQL key 重复而失败」的依据。
 */
class SqlCatalogTests {

    @AfterEach
    void cleanUp() {
        SqlCatalog.clear();
    }

    /** 热加载重建：只清插件来源、内核保留；随后重建同一插件目录不再撞名。 */
    @Test
    void resetExceptKeepsKernelAndDropsPlugins() {
        SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, "-- name: kernel.a\nselect 1\n-- name: kernel.b\nselect 2");
        SqlCatalog.loadText("mock", "-- name: mock.a\nselect 3");

        SqlCatalog.resetExcept(SqlCatalog.KERNEL_SOURCE);

        assertTrue(SqlCatalog.keys().contains("kernel.a"));
        assertTrue(SqlCatalog.keys().contains("kernel.b"));
        assertFalse(SqlCatalog.keys().contains("mock.a"));

        SqlCatalog.loadText("mock", "-- name: mock.a\nselect 3");
        assertEquals("select 3", SqlCatalog.sql("mock.a"));
    }

    /** 不同来源撞同名 key → 直接报错（防复制粘贴撞名）。 */
    @Test
    void duplicateKeyAcrossSourcesRejected() {
        SqlCatalog.loadText("a", "-- name: dup\nselect 1");
        assertThrows(IllegalStateException.class, () -> SqlCatalog.loadText("b", "-- name: dup\nselect 2"));
    }

    /** **精确摘除一个来源**：别的来源的 key 留着（S-209：某个插件停用不该带走别人的目录）。 */
    @Test
    void removeSourceDropsOnlyThatSource() {
        SqlCatalog.loadText(SqlCatalog.KERNEL_SOURCE, "-- name: kernel.a\nselect 1");
        SqlCatalog.loadText("artifact", "-- name: artifact.list\nselect 2");
        SqlCatalog.loadText("ops", "-- name: ops.list\nselect 3");

        assertEquals(1, SqlCatalog.removeSource("artifact"));

        assertFalse(SqlCatalog.keys().contains("artifact.list"), "被摘的来源没了");
        assertTrue(SqlCatalog.keys().contains("kernel.a"), "内核目录不受影响");
        assertTrue(SqlCatalog.keys().contains("ops.list"), "别的插件目录不受影响");
        assertThrows(IllegalStateException.class, () -> SqlCatalog.sql("artifact.list"),
                "摘掉后再取要 fail fast");

        // 摘了能装回来（不撞名）——插件重启走的就是这条
        SqlCatalog.loadText("artifact", "-- name: artifact.list\nselect 2");
        assertEquals("select 2", SqlCatalog.sql("artifact.list"));
    }
}
