package com.bb_docs.hermitix.orbit.agent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 外部 JMeter 的「**装在哪儿 + 怎么起**」——把 `jmcmd.bat` 里 `JAVA_HOME` + `JMETER_HOME` 那套搬进 agent，
 * 并支持**按版本目录名切换 JDK 与 JMeter**（版本 = 基目录下的一级子目录名）。
 *
 * <p>装配规则（{@link #resolve}）：</p>
 * <ol>
 *   <li>给了版本（任务指定 &gt; 执行机默认）且配了**基目录** → 用 `基目录/版本名`；目录不存在直接报错；</li>
 *   <li>否则用**单个安装目录**（`AGENT_JMETER_HOME` / `AGENT_JDK_HOME`，回退 `JMETER_HOME` / `JAVA_HOME`）；</li>
 *   <li>JDK 都没配时回落到 agent 自己的 JVM（`java.home`）。</li>
 * </ol>
 *
 * <p>命令对照 `jmcmd.bat`：选 JDK 的 java → 堆 / 元空间 → `-D` → `java -jar ApacheJMeter.jar -n -t ... -l ...`。
 * {@link #command} 是**纯函数**（只拼字符串），便于单测。</p>
 */
final class JMeterInstall {

    /** 目标 JTL 能被 {@link JtlAggregator} 按列名解析——固定成 CSV、带表头、毫秒时间戳、带活跃线程数 */
    private static final List<String> SAVE_PROPERTIES = List.of(
            "jmeter.save.saveservice.output_format=csv",
            "jmeter.save.saveservice.print_field_names=true",
            "jmeter.save.saveservice.timestamp_format=ms",
            "jmeter.save.saveservice.thread_counts=true");

    final Path jmeterHome;
    final Path jdkHome;

    /** 直接给定两处安装目录（供测试与已解析好的场景使用） */
    JMeterInstall(Path jmeterHome, Path jdkHome) {
        this.jmeterHome = jmeterHome;
        this.jdkHome = jdkHome;
    }

    /** 由 agent 配置 + 任务指定的版本，解析出这次要用的两处安装目录。 */
    static JMeterInstall resolve(AgentConfig config, String jmeterVersion, String jdkVersion) {
        Path jmeter = resolveHome(config.jmeterBaseDir, config.jmeterHome, config.jmeterVersion, jmeterVersion,
                "JMeter", null);
        // JDK 兜底：都没配就用 agent 自身的 JVM（把「至少能跑」照顾好）
        Path jdk = resolveHome(config.jdkBaseDir, config.jdkHome, config.jdkVersion, jdkVersion,
                "JDK", Path.of(System.getProperty("java.home")));
        return new JMeterInstall(jmeter, jdk);
    }

    private static Path resolveHome(Path baseDir, Path home, String defaultVersion, String version,
                                    String what, Path fallback) {
        String wanted = version != null && !version.isBlank() ? version : defaultVersion;
        if (baseDir != null && wanted != null && !wanted.isBlank()) {
            Path candidate = baseDir.resolve(wanted);
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            throw new IllegalArgumentException(what + " 版本目录不存在：" + candidate);
        }
        if (home != null && Files.isDirectory(home)) {
            return home;
        }
        if (fallback != null && Files.isDirectory(fallback)) {
            return fallback;
        }
        throw new IllegalStateException(what + " 未配置：请给 " + what + " 安装目录，或配基目录 + 版本名");
    }

    /** JDK 的 java 可执行文件（Windows 是 java.exe）。 */
    Path javaExecutable() {
        Path bin = jdkHome.resolve("bin");
        Path windows = bin.resolve("java.exe");
        return Files.isRegularFile(windows) ? windows : bin.resolve("java");
    }

    /**
     * 组装启动命令（对照 jmeter.bat）。
     *
     * @param jmx           已改写的脚本
     * @param jtl           结果 CSV 输出
     * @param log           JMeter 日志
     * @param logLevel      日志级别（落 -L）
     * @param heap          JVM 堆参数（如 `-Xms1g -Xmx1g`）
     * @param userClasspath 额外的类路径目录（放结果输出的 sink 类；null 表示不加）
     */
    List<String> command(Path jmx, Path jtl, Path log, String logLevel, String heap, Path userClasspath) {
        List<String> command = new ArrayList<>();
        command.add(javaExecutable().toString());
        command.add("-server");
        if (heap != null && !heap.isBlank()) {
            for (String part : heap.trim().split("\\s+")) {
                command.add(part);
            }
        }
        command.add("-XX:MaxMetaspaceSize=512m");
        command.add("-Djmeter.home=" + jmeterHome);
        command.add("-Djava.awt.headless=true");
        // user.classpath 是 **JMeter 属性**（-J），NewDriver 会据此扩展类加载器——
        // 结果输出的 BackendListenerClient 就靠它从外部 JMeter 里加载
        if (userClasspath != null) {
            command.add("-Juser.classpath=" + userClasspath);
        }
        command.add("-jar");
        command.add(jmeterHome.resolve("bin").resolve("ApacheJMeter.jar").toString());
        command.add("-n");
        command.add("-t");
        command.add(jmx.toString());
        command.add("-l");
        command.add(jtl.toString());
        command.add("-j");
        command.add(log.toString());
        command.add("-L");
        command.add(logLevel == null || logLevel.isBlank() ? "ERROR" : logLevel.trim().toUpperCase());
        for (String property : SAVE_PROPERTIES) {
            command.add("-J" + property);
        }
        return command;
    }
}
