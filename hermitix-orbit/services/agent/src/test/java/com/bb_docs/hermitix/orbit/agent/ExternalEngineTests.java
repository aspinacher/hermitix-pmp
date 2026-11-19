package com.bb_docs.hermitix.orbit.agent;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 外部压测引擎（{@link JMeterInstall}）的**纯逻辑**单测：把 `jmcmd.bat` 那套启动命令拼对。
 * 不起真进程——真跑外部 JMeter 需要机器上有 JDK + JMeter 安装，是集成环境的事。
 */
class ExternalEngineTests {

    private static final Path JMETER = Path.of("/opt/jmeter/apache-jmeter-5.6.3");
    private static final Path JDK = Path.of("/opt/jdk/jdk8u492-b08");

    private static JMeterInstall install() {
        return new JMeterInstall(JMETER, JDK);
    }

    private static String joined(List<String> command) {
        return String.join(" ", command);
    }

    @Test
    void 启动命令对照jmeter_bat() {
        Path jmx = Path.of("/w/script.jmx");
        Path jtl = Path.of("/w/result.jtl");
        Path log = Path.of("/w/jmeter.log");
        String line = joined(install().command(jmx, jtl, log, "info", "-Xms2g -Xmx2g", null));
        // 用 Path 归一化拼期望串，跨平台（Windows 是反斜杠）都能对上
        assertTrue(line.contains(JDK.resolve("bin").resolve("java").toString()), line);
        assertTrue(line.contains("-Djmeter.home=" + JMETER), line);
        assertTrue(line.contains("-jar " + JMETER.resolve("bin").resolve("ApacheJMeter.jar")), line);
        assertTrue(line.contains("-Xms2g -Xmx2g"), line);
        // 非 GUI + 脚本 + 结果 + 日志 + 级别（级别大写）
        assertTrue(line.contains("-n"), line);
        assertTrue(line.contains("-t " + jmx), line);
        assertTrue(line.contains("-l " + jtl), line);
        assertTrue(line.contains("-L INFO"), line);
        // 结果 CSV 固定成可解析格式
        assertTrue(line.contains("-Jjmeter.save.saveservice.output_format=csv"), line);
        assertTrue(line.contains("-Jjmeter.save.saveservice.print_field_names=true"), line);
    }

    @Test
    void 结果输出类路径经user_classpath下发() {
        String line = joined(install().command(Path.of("/w/a.jmx"), Path.of("/w/a.jtl"),
                Path.of("/w/a.log"), "ERROR", "", Path.of("/w/sink-classes")));
        assertTrue(line.contains("-Juser.classpath=" + Path.of("/w/sink-classes")), line);
    }

    @Test
    void 没给类路径就不带该项且级别缺省ERROR() {
        List<String> command = install().command(Path.of("/w/a.jmx"), Path.of("/w/a.jtl"),
                Path.of("/w/a.log"), null, "", null);
        assertTrue(command.stream().noneMatch(arg -> arg.startsWith("-Juser.classpath")));
        assertEquals("ERROR", command.get(command.indexOf("-L") + 1));
    }
}
