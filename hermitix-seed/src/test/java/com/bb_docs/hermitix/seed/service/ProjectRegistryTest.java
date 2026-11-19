package com.bb_docs.hermitix.seed.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 系统 / 项目 / 迭代三层注册表（docs/33）。
 *
 * <p>三条主线：多项目形态的建/切/列；**旧工作区零迁移**（无 systems.yaml 时
 * 一切退化成 default/current，resolve 返回数据目录本身）；路径穿越拦截
 * （项目名会拼进路径）。
 */
class ProjectRegistryTest {

    @Test
    void legacyWorkspaceBehavesAsImplicitDefault(@TempDir Path dir) throws Exception {
        // 老工作区：只有 hermitix-seed.yaml，没有 systems.yaml
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n");
        Files.writeString(dir.resolve("a.groovy"), "dataset(\"x\") { rows 1 }\n");

        ProjectRegistry registry = ProjectRegistry.at(dir);

        assertTrue(!registry.isMultiProject());
        assertEquals(List.of("default"), registry.projects());
        assertEquals("default", registry.currentProject());
        assertEquals(List.of("current"), registry.iterations("default"));
        assertEquals(dir, registry.resolve(), "旧工作区 resolve 应回数据目录本身——零迁移");
    }

    @Test
    void createProjectAndIterationSwitchesCurrent(@TempDir Path dir) {
        ProjectRegistry registry = ProjectRegistry.at(dir);
        bootstrap(dir, registry);

        registry.createProject("核心系统");
        assertEquals("核心系统", registry.currentProject());

        String first = registry.currentIteration("核心系统");
        registry.createIteration("核心系统", "V2.4");
        assertEquals("V2.4", registry.currentIteration("核心系统"),
                "新建迭代即成为当前迭代");

        registry.setCurrentIteration("核心系统", first);
        assertEquals(first, registry.currentIteration("核心系统"));

        Path iterationDir = registry.iterationDir("核心系统", "V2.4");
        assertTrue(Files.isDirectory(iterationDir.resolve("scripts")),
                "迭代骨架应含 scripts 等子目录");
        assertTrue(Files.isDirectory(iterationDir.resolve("output")));
    }

    @Test
    void duplicateCreationIsRejected(@TempDir Path dir) {
        ProjectRegistry registry = ProjectRegistry.at(dir);
        bootstrap(dir, registry);

        registry.createProject("信贷中台");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> registry.createProject("信贷中台"));
        assertTrue(e.getMessage().contains("已存在"), e.getMessage());

        String placeholder = registry.currentIteration("信贷中台");
        assertThrows(IllegalArgumentException.class,
                () -> registry.createIteration("信贷中台", placeholder),
                "同名迭代不可重复创建");
    }

    /** 项目名/迭代名会拼进路径：穿越名必须在入口拦住。 */
    @Test
    void pathTraversalNamesAreRejected(@TempDir Path dir) {
        ProjectRegistry registry = ProjectRegistry.at(dir);
        bootstrap(dir, registry);

        for (String evil : new String[] {"../外面", "a/b", "..", ".", "C:"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> registry.createProject(evil), evil);
            assertThrows(IllegalArgumentException.class,
                    () -> registry.iterationDir("核心系统", evil), evil);
        }
        // 越界目录不能被创建出来
        assertTrue(!Files.exists(dir.getParent().resolve("外面")));
    }

    /** 注册表指针跨进程持久：重建 registry 对象后读到同一指针。 */
    @Test
    void pointersSurviveReopen(@TempDir Path dir) {
        ProjectRegistry registry = ProjectRegistry.at(dir);
        bootstrap(dir, registry);
        registry.createProject("信贷中台");
        registry.createIteration("信贷中台", "V3.0");

        ProjectRegistry reopened = ProjectRegistry.at(dir);
        assertEquals("信贷中台", reopened.currentProject());
        assertEquals("V3.0", reopened.currentIteration("信贷中台"));
    }

    /**
     * 手写注册表里 **YAML 标量类型**的 current 也要认。
     *
     * <p>{@code current: 202611} 无引号 → SnakeYAML 解析成 Integer。
     * 早先 {@code instanceof String} 失败后静默兜底到字母序最后一个迭代：
     * 用户写 202611、引擎开 V2.4，无任何提示（2026-11-15 实测）。
     * 写入侧 dump 会加引号，但用户一定会手改这两个文件。
     */
    @Test
    void unquotedNumericCurrentIsHonoured(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve(ProjectRegistry.SYSTEMS_FILE),
                "current: 种子项目\n");
        ProjectRegistry.at(dir).createProject("种子项目");
        // 手写（无引号）数字迭代名——模拟用户编辑
        Path itDir = dir.resolve("projects").resolve("种子项目").resolve("iterations");
        Files.createDirectories(itDir.resolve("202601"));
        Files.createDirectories(itDir.resolve("202602"));
        Files.writeString(dir.resolve("projects").resolve("种子项目")
                        .resolve(ProjectRegistry.REGISTRY_FILE),
                "current: 202601\n");

        ProjectRegistry reopened = ProjectRegistry.at(dir);
        assertEquals("202601", reopened.currentIteration("种子项目"),
                "无引号的数字 current 必须被认成 202601，而不是兜底到字母序最后的 202602");
    }

    /** 把旧工作区升到多项目：建 systems.yaml 后 default 不再隐式存在。 */
    @Test
    void bootstrapThenMultiProject(@TempDir Path dir) {
        ProjectRegistry registry = ProjectRegistry.at(dir);
        bootstrap(dir, registry);

        assertTrue(registry.isMultiProject());
        String current = registry.currentIteration("试点项目");
        assertEquals(dir.resolve("projects").resolve("试点项目")
                        .resolve("iterations").resolve(current),
                registry.resolve(),
                "resolve 应指向当前项目的当前迭代目录");
    }

    /** 建立最小多项目形态：手写 systems.yaml + 首个项目。 */
    private static void bootstrap(Path dir, ProjectRegistry registry) {
        try {
            Files.writeString(dir.resolve(ProjectRegistry.SYSTEMS_FILE),
                    "current: 试点项目\n");
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        // systems.yaml 存在但没有项目目录：currentProject 会失败，
        // 所以 bootstrap 直接用 createProject 建一个（它自己会写指针）
        ProjectRegistry fresh = ProjectRegistry.at(dir);
        fresh.createProject("试点项目");
    }
}
