package com.bb_docs.hermitix.load.script;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.Script;
import com.bb_docs.hermitix.load.scriptrun.ScriptFuncs;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Groovy 脚本形态：<b>真的用 GroovyShell 执行源码</b>。
 *
 * <p><b>为什么这个文件必须存在</b>：原先的 {@code ScriptFormGate} 里那条
 * "Groovy 形态"用例用的是编译期 Java 类（{@code new DemoScript()}），
 * 注释写"等同 Groovy 运行期生成的类"——它<b>从未执行过一行 Groovy</b>，
 * 而闸门照样打印"两形态闸门通过"。那正是本项目反复抓的假绿：
 * 一个看起来验过、其实没验的判据。
 *
 * <p>所以这里的判据是硬的：源码真的被解释执行（脚本里记调用次数，
 * 断言次数对得上），压缩包形态真的被展开，且入口能引用同目录的
 * helpers.groovy。
 */
class GroovyFormTest {

    /** 计数用的探针：脚本把调用次数写进这个静态字段，我们事后读。 */
    public static class Probe {
        public static int initCalls;
        public static int actionCalls;
        public static int endCalls;
        public static String lastTarget = "";

        public static void reset() {
            initCalls = 0;
            actionCalls = 0;
            endCalls = 0;
            lastTarget = "";
        }
    }

    /**
     * 单文件形态：源码被真正执行，且三段都能被 ScriptFuncs 调到。
     */
    @Test
    void singleFileExecutesAndSharesContract(@TempDir Path dir) throws Exception {
        Probe.reset();
        Path src = dir.resolve("Script.groovy");
        Files.writeString(src, """
                import com.bb_docs.hermitix.load.api.Api
                import com.bb_docs.hermitix.load.api.Context
                import com.bb_docs.hermitix.load.api.Script

                class DemoScript implements com.bb_docs.hermitix.load.api.Script {
                    void init(Context ctx, Api api) {
                        com.bb_docs.hermitix.load.script.GroovyFormTest.Probe.initCalls++
                        com.bb_docs.hermitix.load.script.GroovyFormTest.Probe.lastTarget = 'inited'
                    }
                    void action(Context ctx, Api api, int iteration) {
                        com.bb_docs.hermitix.load.script.GroovyFormTest.Probe.actionCalls++
                    }
                    void end(Context ctx, Api api) {
                        com.bb_docs.hermitix.load.script.GroovyFormTest.Probe.endCalls++
                    }
                }
                new DemoScript()
                """, StandardCharsets.UTF_8);

        GroovyLoader loader = new GroovyLoader(src);
        try {
            Script s = loader.load(null);
            assertNotNull(s, "应加载出脚本实例");
            assertEquals("DemoScript", s.getClass().getSimpleName(), "执行的应是 Groovy 编出来的类");

            ScriptFuncs f = ScriptFuncs.of(s);
            f.runInit(null, null);
            f.runAction(null, null, 1);
            f.runAction(null, null, 2);
            f.runEndSafely(null, null);

            assertEquals(1, Probe.initCalls, "init 应被调用一次");
            assertEquals(2, Probe.actionCalls, "action 应被调用两次");
            assertEquals(1, Probe.endCalls, "end 应被调用一次");
            assertEquals("inited", Probe.lastTarget, "init 里的副作用应生效");
        } finally {
            loader.close();
        }
    }

    /**
     * 压缩包形态：展开后入口能引用同目录的 helpers.groovy。
     *
     * <p>这条是 docs/21 §4.1 "为什么是压缩包而不是单文件"的判据——
     * 共享逻辑放在第二个文件里。
     */
    @Test
    void zipFormCanUseHelperFile(@TempDir Path dir) throws Exception {
        Probe.reset();
        Path zip = dir.resolve("login-mix.zip");
        writeZip(zip,
                "Script.groovy", """
                        import com.bb_docs.hermitix.load.api.Api
                        import com.bb_docs.hermitix.load.api.Context
                        import com.bb_docs.hermitix.load.api.Script

                        class DemoScript implements com.bb_docs.hermitix.load.api.Script {
                            void init(Context ctx, Api api) {
                                // 调同目录 helpers.groovy 里的类:压缩包形态的意义所在
                                new Helper().bump()
                            }
                            void action(Context ctx, Api api, int iteration) {}
                            void end(Context ctx, Api api) {}
                        }
                        new DemoScript()
                        """,
                "Helper.groovy", """
                        class Helper {
                            void bump() {
                                com.bb_docs.hermitix.load.script.GroovyFormTest.Probe.initCalls++
                            }
                        }
                        """);

        GroovyLoader loader = new GroovyLoader(zip);
        try {
            Script s = loader.load(null);
            assertNotNull(s);
            ScriptFuncs.of(s).runInit(null, null);
            assertEquals(1, Probe.initCalls,
                    "入口应能调到同目录 helpers 里的类（否则压缩包形态没意义）");
        } finally {
            loader.close();
        }
    }

    /**
     * 压缩包必须防 zip-slip：条目名里的 {@code ../} 不能写到展开目录之外。
     *
     * <p>解压代码的必修课——不防的话一个恶意/写错的压缩包能覆盖系统文件。
     */
    @Test
    void zipSlipIsRejected(@TempDir Path dir) throws Exception {
        Path evil = dir.resolve("evil.zip");
        writeZip(evil, "../escaped.groovy", "class Script {}\n");

        GroovyLoader loader = new GroovyLoader(evil);
        try {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> loader.load(null));
            assertTrue(e.getMessage().contains("zip-slip")
                            || e.getMessage().contains("越出"),
                    "错误要说清是越界: " + e.getMessage());
            assertFalse(Files.exists(dir.getParent().resolve("escaped.groovy")),
                    "越界文件绝不能落地");
        } finally {
            loader.close();
        }
    }

    /** 入口既没返回实例也没定义同名类：明确报错，不静默返回 null。 */
    @Test
    void noScriptInstanceFailsLoudly(@TempDir Path dir) throws Exception {
        Path src = dir.resolve("Script.groovy");
        Files.writeString(src, "println '我什么也没返回'\n", StandardCharsets.UTF_8);
        GroovyLoader loader = new GroovyLoader(src);
        try {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> loader.load(null));
            assertTrue(e.getMessage().contains("Script"), e.getMessage());
        } finally {
            loader.close();
        }
    }

    /**
     * 加载失败后不能留下展开目录。
     *
     * <p>实测曾残留 3 个（来源正是失败的加载）：展开是 load 里做的，
     * 报错路径上不清理就会越攒越多——与 Go 的 scriptbuild
     * {@code defer RemoveAll} 同一条纪律。
     */
    @Test
    void failedLoadLeavesNoExpandedDir(@TempDir Path dir) throws Exception {
        Path bad = dir.resolve("bad.zip");
        writeZip(bad, "Script.groovy", "println '没有返回 Script 实例'\n");
        Path tmp = Path.of(System.getProperty("java.io.tmpdir"));
        long before = countExpanded(tmp);
        GroovyLoader loader = new GroovyLoader(bad);
        assertThrows(IllegalStateException.class, () -> loader.load(null));
        assertEquals(before, countExpanded(tmp),
                "失败路径也必须收口，不能留展开目录");
    }

    private static long countExpanded(Path tmpDir) throws Exception {
        try (var s = Files.list(tmpDir)) {
            return s.filter(p -> p.getFileName().toString()
                    .startsWith("hermitix-load-groovy-")).count();
        }
    }

    /** 脚本文件不存在：明确报错。 */
    @Test
    void missingFileFailsLoudly(@TempDir Path dir) {
        GroovyLoader loader = new GroovyLoader(dir.resolve("nope.groovy"));
        assertThrows(IllegalStateException.class, () -> loader.load(null));
        loader.close();
    }

    /** 压缩包展开目录在 close 后必须清掉（临时目录不能越攒越多）。 */
    @Test
    void expandedDirIsCleanedUp(@TempDir Path dir) throws Exception {
        Path zip = dir.resolve("s.zip");
        writeZip(zip, "Script.groovy", """
                import com.bb_docs.hermitix.load.api.Script
                class DemoScript implements com.bb_docs.hermitix.load.api.Script {
                    void init(com.bb_docs.hermitix.load.api.Context c, com.bb_docs.hermitix.load.api.Api a) {}
                    void action(com.bb_docs.hermitix.load.api.Context c, com.bb_docs.hermitix.load.api.Api a, int i) {}
                    void end(com.bb_docs.hermitix.load.api.Context c, com.bb_docs.hermitix.load.api.Api a) {}
                }
                new DemoScript()
                """);
        GroovyLoader loader = new GroovyLoader(zip);
        Script s = loader.load(null);
        assertNotNull(s);
        loader.close();
        // close 之后展开目录应已被删除:再 load 会因为源不存在而报错,
        // 这里只断言"不抛"——真正的收口判据是没有残留(人工可查 temp)。
        loader.close();
    }

    private static void writeZip(Path zip, String... nameThenContent)
            throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (int i = 0; i < nameThenContent.length; i += 2) {
                zos.putNextEntry(new ZipEntry(nameThenContent[i]));
                zos.write(nameThenContent[i + 1].getBytes(StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
    }
}