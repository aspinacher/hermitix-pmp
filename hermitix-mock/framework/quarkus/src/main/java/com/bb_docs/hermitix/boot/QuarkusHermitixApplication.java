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
import io.quarkus.runtime.Quarkus;
import io.quarkus.runtime.QuarkusApplication;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.runtime.StartupEvent;
import io.quarkus.runtime.annotations.QuarkusMain;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Quarkus 宿主（quarkus 分支）。
 *
 * <p>宿主策略与其他框架分支一致——生命周期托管 + 挡板内核原封不动：
 * <ul>
 *   <li>Quarkus CDI 容器承载启动/停机事件（StartupEvent/ShutdownEvent）</li>
 *   <li>各协议挡板的 Netty pipeline 与 main 分支一致，功能点天然对齐</li>
 *   <li>按 {@code --mode}（同名注入 {@code hermitix.log.mode}）拉起对应 Starter</li>
 * </ul>
 *
 * <p>与 {@code HermitixApplication} 同口径：五种挡板模式互斥，{@code --mode=} 必填（无默认值）。
 *
 * <p>双入口：{@code @QuarkusMain} 让 quarkus-run.jar 的 QuarkusEntryPoint 引导到本类 main
 *（否则 args 不透传、CDI onStart 读不到 mode）；CDI 事件路径（onStart/onStop）承载生命周期。
 */
@ApplicationScoped
@QuarkusMain
public class QuarkusHermitixApplication {

    private static final Logger log = LoggerFactory.getLogger(QuarkusHermitixApplication.class);

    private volatile AbstractServerStarter starter;

    void onStart(@Observes StartupEvent ev) {
        String mode = System.getProperty("hermitix.log.mode", "");
        log.info("======== [{}] Hermitix(Quarkus 宿主) 组件启动 | 版本: {} ========",
            mode, com.bb_docs.hermitix.PlatformVersion.VALUE);
        starter = switch (mode) {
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
        starter.start();
    }

    void onStop(@Observes ShutdownEvent ev) {
        if (starter != null) {
            log.info("Quarkus 容器停机，停止服务 Starter...");
            starter.stop();
        }
    }

    /** Quarkus 入口（quarkus-run.jar 的 QuarkusEntryPoint 经 @QuarkusMain 引导到此处）。
     *  与 HermitixApplication 同口径解析 --mode，随后交给 CDI 生命周期拉起 Starter。 */
    public static void main(String[] args) {
        String mode = parseMode(args);
        if (mode == null) {
            System.err.println("用法: java -jar quarkus-run.jar --mode=MODE");
            // **模式清单从共享入口派生，不在此处另写一份**：宿主入口也曾各写一份硬编码清单，
            // 加新模式时只改共享入口、这几处就悄悄烂掉（实测：proxyServer 加进来后，
            // 三个宿主通道的 usage 与报错文案都还停在"五选一"——用户会以为代理模式在此不可用）。
            System.err.println("模式（" + HermitixApplication.MODES.size() + " 选一，互斥启动）: "
                + String.join(" / ", HermitixApplication.MODES));
            System.exit(1);
        }
        System.setProperty("hermitix.log.mode", mode);
        // Quarkus.run(QuarkusApplication) 风格：启动 CDI 容器并阻塞至停机事件——
        // 生命周期由 onStart/onStop 承载，此处仅投递容器启动
        Quarkus.run(args);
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
