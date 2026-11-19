package com.bb_docs.hermitix.boot;

import com.bb_docs.hermitix.HermitixApplication;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import com.bb_docs.hermitix.mock.server.http.HttpServerStarter;
import com.bb_docs.hermitix.mock.server.job.JobServerStarter;
import com.bb_docs.hermitix.mock.server.mq.MqServerStarter;
import com.bb_docs.hermitix.mock.server.tcp.TcpServerStarter;
import com.bb_docs.hermitix.mock.server.proxy.ProxyServerStarter;
import com.bb_docs.hermitix.mock.server.kafka.KafkaServerStarter;
import com.bb_docs.hermitix.mock.server.mqtt.MqttServerStarter;
import com.bb_docs.hermitix.mock.server.file.FileServerStarter;
import com.bb_docs.hermitix.mock.server.war.WarServerStarter;
import io.micronaut.context.annotation.Context;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Micronaut 宿主（micronaut 分支）。
 *
 * <p>宿主策略与其他框架分支一致——生命周期托管 + 挡板内核原封不动：
 * <ul>
 *   <li>Micronaut DI 容器（{@code @Context} 单例）承载 Starter 构造与销毁</li>
 *   <li>各协议挡板的 Netty pipeline 与 main 分支一致，功能点天然对齐</li>
 *   <li>按 {@code --mode}（同名注入 {@code hermitix.log.mode}）拉起对应 Starter</li>
 * </ul>
 *
 * <p>与 {@code HermitixApplication} 同口径：五种挡板模式互斥，{@code --mode=} 必填（无默认值）。
 */
@Context
public class MicronautHermitixApplication {

    private static final Logger log = LoggerFactory.getLogger(MicronautHermitixApplication.class);

    private final AbstractServerStarter starter;

    public MicronautHermitixApplication() {
        String mode = System.getProperty("hermitix.log.mode", "");
        log.info("======== [{}] Hermitix(Micronaut 宿主) 组件启动 | 版本: {} ========",
            mode, com.bb_docs.hermitix.PlatformVersion.VALUE);
        AbstractServerStarter starter = switch (mode) {
            case "httpServer" -> new HttpServerStarter();
            case "tcpServer" -> new TcpServerStarter();
            case "mqServer" -> new MqServerStarter();
            case "warServer" -> new WarServerStarter();
            case "jobServer" -> new JobServerStarter();
            case "proxyServer" -> new ProxyServerStarter();
            case "kafkaServer" -> new KafkaServerStarter();
            case "mqttServer" -> new MqttServerStarter();
            case "fileServer" -> new FileServerStarter();
            default -> null;
        };
        if (starter == null) {
            log.error("未知启动模式: {}（仅支持 {}）", mode, String.join(" / ", HermitixApplication.MODES));
            System.exit(1);
        }
        this.starter = starter;
        starter.start();
    }

    @PreDestroy
    void onShutdown() {
        log.info("Micronaut 容器停机，停止服务 Starter...");
        if (starter != null) {
            starter.stop();
        }
    }

    /**
     * Micronaut 入口。
     *
     * <p>两个坑（当初实测踩出来的，改动此处前先读）：
     * <ul>
     *   <li><b>CLI 模式不保活</b>：Micronaut 非 HTTP 应用启动后会直接退出，
     *       需显式 {@code join} 把主线程留住；</li>
     *   <li><b>{@code @Context} 惰性不构造</b>：CLI 模式没有 HTTP 触发点，
     *       容器不会主动实例化它，故显式 {@code getBean} 拉起 Starter。</li>
     * </ul>
     */
    public static void main(String[] args) {
        String mode = parseMode(args);
        if (mode == null) {
            System.err.println("用法: java -jar hermitix.jar --mode=MODE");
            // **模式清单从共享入口派生，不在此处另写一份**：宿主入口也曾各写一份硬编码清单，
            // 加新模式时只改共享入口、这几处就悄悄烂掉（实测：proxyServer 加进来后，
            // 三个宿主通道的 usage 与报错文案都还停在"五选一"——用户会以为代理模式在此不可用）。
            System.err.println("模式（" + HermitixApplication.MODES.size() + " 选一，互斥启动）: "
                + String.join(" / ", HermitixApplication.MODES));
            System.exit(1);
        }
        System.setProperty("hermitix.log.mode", mode);
        // 显式包扫描（无 APT 产物时 @Context bean 靠 runtime 扫描注册）
        io.micronaut.context.ApplicationContext ctx =
            io.micronaut.context.ApplicationContext.builder()
                .packages("com.bb_docs.hermitix.boot")
                .start();
        if (!ctx.isRunning()) {
            System.err.println("Micronaut 容器启动失败");
            System.exit(1);
        }
        ctx.getBean(MicronautHermitixApplication.class);
        try {
            Thread.currentThread().join();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static String parseMode(String[] args) {
        for (String arg : args) {
            if (arg.startsWith("--mode=")) {
                return arg.substring("--mode=".length());
            }
        }
        return System.getenv("HERMITIX_MODE");   // 未给 --mode 时回退环境变量；仍无则视为错误
    }
}
