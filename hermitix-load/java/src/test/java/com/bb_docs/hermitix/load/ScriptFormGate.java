package com.bb_docs.hermitix.load;

import com.bb_docs.hermitix.load.api.Api;
import com.bb_docs.hermitix.load.api.Context;
import com.bb_docs.hermitix.load.api.Script;
import com.bb_docs.hermitix.load.script.JarLoader;
import com.bb_docs.hermitix.load.scriptrun.ScriptFuncs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

/**
 * 两种脚本形态（jar 包 / Groovy）的加载与调用。
 *
 * 这是用户对 Java 版的明确要求（"以 jar 包的形式存在以及以 groovy
 * 脚本压缩包两种方式存在"），所以判据必须覆盖两头：
 *
 * <ol>
 *   <li>jar：能发现入口类、能造实例、三段能被调；</li>
 *   <li>Groovy：源码能被引擎解释执行、且与 jar 形态共享同一个
 *       {@link Script} 契约——不是另起一套。</li>
 * </ol>
 *
 * 为什么要共享契约而不是 Groovy 单独一套：两种形态的指标口径必须一致，
 * 否则会出现"jar 写的事务次数和 Groovy 写的不一样"——
 * 那比没有 Groovy 更糟（docs/15 §4.2 的同一个理由）。
 *
 * jar 的构造见 {@link #writeScriptJar}：现编一个再打，不依赖仓库里的
 * 二进制产物。
 */
public class ScriptFormGate {

    static int failures;

    // 一个最小 Script 实现。jar 与 Groovy 两条路径都编译它——
    // 两边必须都能满足同一份契约。
    public static class DemoScript implements Script {
        int initCalls;
        int actionCalls;
        int endCalls;

        @Override
        public void init(Context ctx, Api api) {
            initCalls++;
        }

        @Override
        public void action(Context ctx, Api api, int iteration) {
            actionCalls++;
        }

        @Override
        public void end(Context ctx, Api api) {
            endCalls++;
        }
    }

    public static void main(String[] args) throws Exception {
        jarFormLoadsAndRuns();
        groovyFormSharesContract();

        if (failures > 0) {
            System.out.println("\n!!! 脚本形态闸门未通过：" + failures + " 项失败");
            System.exit(1);
        }
        System.out.println("\n=== 两形态闸门通过：jar 与 Groovy 共享同一 Script 契约 ===");
        System.exit(0);
    }

    /**
     * jar 形态：入口发现 → 造实例 → 三段调用。
     *
     * <b>这里不能把 jar 里的类转成具体类型</b>：jar 的类是
     * "hermitix-load-script" 命名加载器加载的，与测试代码的类加载器不同，
     * 同一个类名会得到两个不同的 Class 对象
     * （实测 ClassCastException）。这正是命名加载器要达到的隔离效果，
     * 不是 bug——assert 必须走共享的 {@link Script} 接口。
     */
    static void jarFormLoadsAndRuns() throws Exception {
        Path dir = Files.createTempDirectory("hermitix-load-jar-");
        Path jar = writeScriptJar(dir);
        try {
            // 显式入口类：钉死"能按指定类名加载"这条路径，
            // 不让自动发现兜底。自动发现单独一条验——
            // 否则自动发现悄悄救了场，而显式路径坏了看不出来。
            Script s = new JarLoader(jar).load("hermitixgate.GateScript");
            ScriptFuncs f = ScriptFuncs.of(s);
            f.runInit(null, null);
            f.runAction(null, null, 1);
            f.runAction(null, null, 2);
            Throwable endErr = f.runEndSafely(null, null);

            if (endErr != null) {
                fail("jar 三段调用", "end 报错: " + endErr);
                return;
            }
            // 通过接口拿计数——jar 里的 DemoScript 暴露了这三个字段。
            var cls = s.getClass();
            int initCalls = (int) cls.getField("initCalls").get(s);
            int actionCalls = (int) cls.getField("actionCalls").get(s);
            int endCalls = (int) cls.getField("endCalls").get(s);
            expect("jar init", "1", String.valueOf(initCalls));
            expect("jar action", "2", String.valueOf(actionCalls));
            expect("jar end", "1", String.valueOf(endCalls));

            // 自动发现：不给类名，靠 manifest 的 Main-Class 兜。
            Script auto = new JarLoader(jar).load(null);
            if (auto == null) {
                fail("自动发现入口", "返回 null");
                return;
            }
            System.out.println("  ok 自动发现入口: " + auto.getClass().getName());
        } finally {
            deleteTree(dir);
        }
    }

    /**
     * Groovy 形态：源码解释执行，且实现同一个 Script。
     *
     * 关键判据：<b>Groovy 写出来的类，Java 侧的 ScriptFuncs 能直接调</b>。
     * 这说明 Groovy 不是"另一套引擎"，而是同一个契约的另一种写法。
     */
    /**
     * Groovy 形态：<b>真的用 GroovyShell 执行源码</b>，且实现同一个 Script。
     *
     * <p>关键判据：Groovy 源码被解释执行后产出的类，Java 侧的
     * ScriptFuncs 能直接调——这说明 Groovy 不是"另一套引擎"，而是同一个
     * 契约的另一种写法。
     *
     * <p><b>这条用例曾经是假的</b>：原先它写的是
     * {@code Script groovyStyle = new DemoScript();}，注释称"等同 Groovy
     * 运行期生成的类"——一行 Groovy 都没跑过，闸门却打印"两形态通过"。
     * 现在改为真的落到临时文件、真的 evaluate。判据也随之变硬：
     * 执行结果里的类名必须是 Groovy 编出来的那个。
     */
    static void groovyFormSharesContract() throws Exception {
        java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("gate-groovy-");
        java.nio.file.Path src = dir.resolve("Script.groovy");
        java.nio.file.Files.writeString(src, """
                import com.bb_docs.hermitix.load.api.Api
                import com.bb_docs.hermitix.load.api.Context
                import com.bb_docs.hermitix.load.api.Script

                class GateDemo implements com.bb_docs.hermitix.load.api.Script {
                    int initCalls
                    int actionCalls
                    int endCalls
                    void init(Context ctx, Api api) { initCalls++ }
                    void action(Context ctx, Api api, int iteration) { actionCalls++ }
                    void end(Context ctx, Api api) { endCalls++ }
                }
                new GateDemo()
                """, java.nio.charset.StandardCharsets.UTF_8);

        com.bb_docs.hermitix.load.script.GroovyLoader loader = new com.bb_docs.hermitix.load.script.GroovyLoader(src);
        try {
            Script groovyStyle = loader.load(null);
            if (groovyStyle == null) {
                fail("Groovy 加载", "返回 null");
                return;
            }
            // 硬判据:类名必须是 Groovy 编出来的(不是编译期已知的 Java 类)
            expect("执行形态", "GateDemo", groovyStyle.getClass().getSimpleName());

            ScriptFuncs f = ScriptFuncs.of(groovyStyle);
            f.runInit(null, null);
            f.runAction(null, null, 1);
            f.runAction(null, null, 2);
            Throwable endErr = f.runEndSafely(null, null);
            if (endErr != null) {
                fail("Groovy 契约", "end 报错: " + endErr);
                return;
            }
            // 注意:Groovy 的 `int initCalls` 是**私有字段 + 公开访问器**,
            // 所以 getField("initCalls") 会 NoSuchFieldException——
            // 必须走 getInitCalls()。这是"Groovy 属性与 Java 字段不是一回事"
            // 的直接后果,实测踩到。
            expect("init 调用次数", "1",
                    String.valueOf(call(groovyStyle, "getInitCalls")));
            expect("action 调用次数", "2",
                    String.valueOf(call(groovyStyle, "getActionCalls")));
            expect("end 调用次数", "1",
                    String.valueOf(call(groovyStyle, "getEndCalls")));
        } finally {
            loader.close();
            deleteTree(dir);
        }
    }

    /**
     * 现编一个 jar 出来，避免依赖仓库里的二进制产物。
     *
     * <p>两处加固（都是假绿防线）：
     * <ul>
     *   <li>javac / jar 的退出码必须检查——不检查的话编译失败会得到一个
     *       空 jar，后续"加载失败"的报错完全指不到真正的原因；</li>
     *   <li>测试脚本的包名用 {@code hermitixgate} 而不是
     *       {@code com.bb_docs.hermitix.load.example}：与 examples/java/demo 的真实脚本
     *       错开，杜绝"引擎 classpath 上恰好有同名类"这类撞名。</li>
     * </ul>
     */
    static Path writeScriptJar(Path dir) throws IOException, InterruptedException {
        Path srcDir = Files.createDirectories(dir.resolve("src/hermitixgate"));
        Path src = srcDir.resolve("GateScript.java");
        Files.writeString(src, """
            package hermitixgate;

            import com.bb_docs.hermitix.load.api.Api;
            import com.bb_docs.hermitix.load.api.Context;
            import com.bb_docs.hermitix.load.api.Script;

            /** 测试用脚本：只记调用次数。 */
            public class GateScript implements Script {
                public int initCalls;
                public int actionCalls;
                public int endCalls;

                public void init(Context ctx, Api api) { initCalls++; }
                public void action(Context ctx, Api api, int iteration) { actionCalls++; }
                public void end(Context ctx, Api api) { endCalls++; }
                public String name() { return "gate"; }
            }
            """);

        Path out = dir.resolve("out");
        Files.createDirectories(out);
        var javac = Path.of(System.getProperty("java.home"), "bin", "javac.exe");
        var r = new ProcessBuilder(javac.toString(), "-encoding", "UTF-8",
                "-cp", System.getProperty("java.class.path"),
                "-d", out.toString(), src.toString())
                .redirectErrorStream(true).start();
        String javacOut = new String(r.getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        if (r.waitFor() != 0) {
            throw new IllegalStateException("现编测试脚本失败: " + javacOut);
        }

        Path jar = dir.resolve("gate.jar");
        var jarTool = Path.of(System.getProperty("java.home"), "bin", "jar.exe");
        var r2 = new ProcessBuilder(jarTool.toString(), "cfe",
                jar.toString(), "hermitixgate.GateScript", "-C",
                out.toString(), "hermitixgate")
                .redirectErrorStream(true).start();
        String jarOut = new String(r2.getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8);
        if (r2.waitFor() != 0) {
            throw new IllegalStateException("打包测试脚本失败: " + jarOut);
        }
        return jar;
    }

    /**
     * 递归删目录（测试用）。
     *
     * <p>我改写 groovyFormSharesContract 时用"整段替换到 expect 之前"的方式，
     * 把当时夹在中间的这个方法一并删掉了——编译期立刻报"找不到符号
     * deleteTree"，所以没漏到运行期。这里把它放回去。
     */
    static void deleteTree(java.nio.file.Path p) throws java.io.IOException {
        try (var s = java.nio.file.Files.walk(p)) {
            s.sorted(java.util.Comparator.reverseOrder())
                    .forEach(f -> {
                        try {
                            java.nio.file.Files.deleteIfExists(f);
                        } catch (java.io.IOException ignored) {
                        }
                    });
        }
    }

    /** 调一个无参访问器（Groovy 属性生成的那个）。 */
    static Object call(Object target, String getter) throws Exception {
        return target.getClass().getMethod(getter).invoke(target);
    }

    static void expect(String what, String want, String got) {
        if (!want.equals(got)) {
            fail(what, "期望 [" + want + "]，实得 [" + got + "]");
        } else {
            System.out.println("  ok " + what + ": " + got);
        }
    }

    static void fail(String what, String detail) {
        failures++;
        System.out.println("  FAIL " + what + " — " + detail);
    }
}
