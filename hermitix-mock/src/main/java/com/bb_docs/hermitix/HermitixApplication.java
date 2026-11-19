package com.bb_docs.hermitix;

import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.http.HttpServerStarter;
import com.bb_docs.hermitix.mock.server.mq.MqServerStarter;
import com.bb_docs.hermitix.mock.server.war.WarServerStarter;
import com.bb_docs.hermitix.mock.server.proxy.ProxyServerStarter;
import com.bb_docs.hermitix.mock.server.job.JobServerStarter;
import com.bb_docs.hermitix.mock.server.tcp.TcpServerStarter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * Hermitix 统一启动入口（纯 Netty，无中间件）。
 *
 * <p>仅负责解析 {@code --mode} 参数，并委托给对应的服务启动器。
 * 各模式互斥：一次进程只允许启动一种挡板协议服务。
 * 具体协议配置（端口、脚本目录等）由各启动器自行从配置文件读取。
 *
 * <p>启动示例：
 * <pre>
 * java -jar hermitix.jar --mode=httpServer
 * java -jar hermitix.jar --mode=tcpServer
 * java -jar hermitix.jar --mode=mqServer
 * java -jar hermitix.jar --mode=warServer
 * java -jar hermitix.jar --mode=jobServer
 * </pre>
 */
public class HermitixApplication {

    /**
     * 支持的运行模式名——**唯一事实来源**。
     *
     * <p>为什么单列：模式名原先在三处各写一份（switch 分支、未知模式报错文案、printUsage 清单），
     * 加新模式时漏改任一处就会出"某处不认这个模式"的怪象（usage 里列着却报未知模式，或反之），
     * 而 {@code check_new_protocol} 只查 switch、测试也只覆盖 parseMode——没人守另外两份。
     * 收敛成一份后，新增模式只要动这里 + 加 case。
     *
     * <p><b>必须 public</b>：三个宿主入口（{@code com.bb_docs.hermitix.boot.*HermitixApplication}）
     * 在**别的包**，原先各写了一份硬编码清单——proxyServer 加进来后，三个宿主通道的
     * usage 与报错文案都还停在"五选一"，用户会以为代理模式在宿主上不可用（实测如此）。
     * 它们也要从这里派生，故对包外可见。
     */
    public static final List<String> MODES = List.of(
        "httpServer", "tcpServer", "mqServer", "warServer", "jobServer", "proxyServer", "kafkaServer", "mqttServer", "fileServer");

    public static void main(String[] args) {
        String mode = parseMode(args);

        if (mode == null) {
            printUsage();
            System.exit(1);
        }

        // 组件标识**先于 logger 初始化**注入：logback 的 [%MODE] 列是**配置期**解析
        // `${hermitix.log.mode:-...}`——若用静态 logger 字段，它会在 main 之前就触发 logback 初始化、
        // 此时属性尚未设、列取到默认值。故这里先 setProperty，再取 logger（本地变量，钩子可捕获）。
        System.setProperty("hermitix.log.mode", mode);
        Logger log = LoggerFactory.getLogger(HermitixApplication.class);

        log.info("======== [{}] Hermitix 组件启动 | 版本: {} ========", mode, PlatformVersion.VALUE);

        // 各模式互斥：一次进程只启动一种挡板协议服务
        AbstractServerStarter starter = switch (mode) {
            case "httpServer" -> new HttpServerStarter();
            case "tcpServer" -> new TcpServerStarter();
            case "mqServer" -> new MqServerStarter();
            case "warServer" -> new WarServerStarter();
            case "jobServer" -> new JobServerStarter();
            case "proxyServer" -> new ProxyServerStarter();
            case "kafkaServer" -> new com.bb_docs.hermitix.mock.server.kafka.KafkaServerStarter();
            case "mqttServer" -> new com.bb_docs.hermitix.mock.server.mqtt.MqttServerStarter();
            case "fileServer" -> new com.bb_docs.hermitix.mock.server.file.FileServerStarter();
            default -> null;
        };
        if (starter == null) {
            log.error("未知启动模式: {}（仅支持 {}）", mode, String.join(" / ", MODES));
            printUsage();
            System.exit(1);
        }

        // 关闭钩子：**真正优雅停止**服务（关通道/线程池/Groovy 类加载器），而不只是打一行日志
        AbstractServerStarter finalStarter = starter;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            log.info("关闭钩子触发，正在停止服务...");
            try {
                finalStarter.stop();
            } catch (Throwable t) {
                log.error("停止服务时出错", t);
            }
            log.info("Hermitix 已停止");
        }));

        starter.start();

        // 保持主线程存活
        try {
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.info("主线程中断，正在退出...");
        }
    }

    /** 仅解析 --mode 参数（package 可见以便单测）。 */
    static String parseMode(String[] args) {
        for (String arg : args) {
            if (arg.startsWith("--mode=")) {
                return arg.substring("--mode=".length());
            }
            if (arg.equals("--help") || arg.equals("-h")) {
                return null; // 触发打印帮助并退出
            }
        }
        return null; // 无 --mode 视为错误，打印帮助
    }

    /** 模式 → usage 里的一句话描述。只影响 usage 文案，不影响能不能启动。 */
    static final Map<String, String> MODE_DESC = Map.of(
        "httpServer", "启动 HTTP 挡板服务",
        "tcpServer", "启动 TCP 挡板服务",
        "mqServer", "启动 MQ（STOMP）挡板服务",
        "warServer", "加载第三方 war 包作为挡板运行",
        "jobServer", "定时任务挡板（周期执行交易脚本）",
        "proxyServer", "正向代理挡板（转发到上游并记录请求/响应）",
        "kafkaServer", "Kafka 挡板（生产端协议模拟，消息入内存存储）",
        "mqttServer", "MQTT 挡板（3.1.1 broker 最小集：连接/发布/订阅）",
        "fileServer", "HTTP 文件服务（上传/下载/列表/删除，对账文件 curl 拉推）");

    /** 打印帮助信息。模式清单由 {@link #MODES} 派生，避免与 switch 各写一份而漂移。 */
    private static void printUsage() {
        System.out.println("用法: java -jar hermitix.jar --mode=MODE");
        System.out.println("模式（" + MODES.size() + " 选一，互斥启动）:");
        for (String m : MODES) {
            System.out.printf("  %-13s %s%n", m, MODE_DESC.getOrDefault(m, ""));
        }
        System.out.println();
        System.out.println("配置说明：");
        System.out.println("  HTTP 服务配置：application-httpServer.yaml / hermitix.httpServer.*");
        System.out.println("  TCP 服务配置：application-tcpServer.yaml / hermitix.tcpServer.*");
        System.out.println("  MQ 服务配置：application-mqServer.yaml / hermitix.mqServer.*");
        System.out.println("  WAR 服务配置：application-warServer.yaml / hermitix.warServer.*");
        System.out.println("  JOB 服务配置：application-jobServer.yaml / hermitix.jobServer.*");
        System.out.println("  代理服务配置：application-proxyServer.yaml / hermitix.proxyServer.*");
        System.out.println("  通用配置：application.yaml / hermitix.*");
    }
}
