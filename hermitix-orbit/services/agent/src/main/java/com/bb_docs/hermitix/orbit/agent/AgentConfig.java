package com.bb_docs.hermitix.orbit.agent;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * 执行机配置：全部来自环境变量（容器一等公民），零配置文件。
 *
 * <p>命名与平台容器一致（`PLATFORM_URL` 对应平台的 `SERVER_PORT` 语义，其余 `AGENT_*`
 * 只属执行机）。并发上限的含义见 {@link #concurrency}——V1 固定单并发是刻意的。</p>
 */
final class AgentConfig {

    /** 平台地址（如 http://app:8080 或 http://host.docker.internal:8080） */
    final String platformUrl = env("PLATFORM_URL", "http://localhost:8080");
    /** 服务账号（管理员预建并授予 executor:manage；执行机只认这一种身份） */
    final String username = env("AGENT_USERNAME", "perf-agent");
    final String password = env("AGENT_PASSWORD", "");
    /** 节点名：必须与平台预建的 executor_node.name 一致（注册按名认领身份） */
    final String nodeName = env("AGENT_NODE_NAME", "agent-1");
    /**
     * 并发上限：同时持有的执行数。**V1 固定 1**——JMeter 的静态状态
     * （JMeterProperties / SaveService）在同进程多引擎下不安全，先单并发跑通，多引擎验证后再放开。
     */
    final int concurrency = 1;
    /** 心跳与领取轮询间隔（秒）；空闲期心跳即存活证明，有活时领取搭同一班轮询 */
    final int pollSeconds = Integer.parseInt(env("AGENT_POLL_SECONDS", "5"));

    // ── 压测引擎（内嵌 / 外部进程）与 **可更换的 JMeter / JDK 版本** ──
    // 外部引擎照 `jmcmd.bat` 那套：给一个 JDK + 一个 JMeter 安装目录，起 `java -jar ApacheJMeter.jar` 子进程。
    // 「版本」= 安装目录下的一级子目录名（如 apache-jmeter-5.6.3 / jdk8u492-b08），于是换版本 = 换目录名。
    /** `embedded`（默认，JMeter 在 agent JVM 内）或 `external`（起外部 JMeter 进程，可换版本） */
    final String engine = env("AGENT_JMETER_ENGINE", "embedded");
    /** 放多个 JMeter 安装的**基目录**（其下每个子目录一份，子目录名即版本名） */
    final Path jmeterBaseDir = path(env("AGENT_JMETER_BASE_DIR", ""));
    /** 单个 JMeter 安装目录（没配基目录 / 没给版本时用它；对应 jmcmd.bat 的 JMETER_HOME） */
    final Path jmeterHome = path(env("AGENT_JMETER_HOME", env("JMETER_HOME", "")));
    /** 放多个 JDK 的**基目录**（其下每个子目录一个 JDK，子目录名即版本名） */
    final Path jdkBaseDir = path(env("AGENT_JDK_BASE_DIR", ""));
    /** 单个 JDK 目录（对应 jmcmd.bat 的 JAVA_HOME） */
    final Path jdkHome = path(env("AGENT_JDK_HOME", env("JAVA_HOME", "")));
    /** 执行机**默认** JMeter 版本（claim 未指定时用）；对应基目录下的子目录名 */
    final String jmeterVersion = env("AGENT_JMETER_VERSION", "");
    /** 执行机**默认** JDK 版本（claim 未指定时用） */
    final String jdkVersion = env("AGENT_JDK_VERSION", "");
    /** 外部引擎的 JVM 堆参数（对照 jmcmd.bat 的 HEAP） */
    final String jmeterHeap = env("AGENT_JMETER_HEAP", "-Xms1g -Xmx1g");

    /** 空串 → null（不设），便于「有没有配」判断 */
    private static Path path(String value) {
        return value == null || value.isBlank() ? null : Path.of(value.trim());
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /** 诊断用：打印时隐藏口令 */
    Map<String, String> describe() {
        Map<String, String> info = new HashMap<>();
        info.put("platformUrl", platformUrl);
        info.put("username", username);
        info.put("nodeName", nodeName);
        info.put("concurrency", String.valueOf(concurrency));
        info.put("pollSeconds", String.valueOf(pollSeconds));
        info.put("engine", engine);
        if ("external".equalsIgnoreCase(engine)) {
            info.put("jmeterBaseDir", String.valueOf(jmeterBaseDir));
            info.put("jmeterHome", String.valueOf(jmeterHome));
            info.put("jdkBaseDir", String.valueOf(jdkBaseDir));
            info.put("jdkHome", String.valueOf(jdkHome));
            info.put("jmeterVersion", jmeterVersion);
            info.put("jdkVersion", jdkVersion);
        }
        return info;
    }
}
