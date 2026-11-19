package com.bb_docs.hermitix.mock.server.mqtt;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractServerStarter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * MQTT Server 启动器（M11）：单实例 Netty 骨架，无脚本引擎（协议层挡板）。
 *
 * <p>配置来自 application-mqttServer.yaml：{@code hermitix.mqttServer.port}
 * （缺省 1883 = MQTT 标准端口）；{@code hermitix.mqttServer.auth.users}
 * （user→password 表，非空即启用鉴权）。
 *
 * <p>诚实边界：QoS2 出站/鉴权账号体系外的一切（TLS 等）不做；retain/will/内存订阅态
 * 见《挡板运行时/08-MQTT挡板》限制表。
 */
public class MqttServerStarter extends AbstractServerStarter {

    private static final Logger log = LoggerFactory.getLogger(MqttServerStarter.class);

    public MqttServerStarter() {
        int port = config.getInt("hermitix.mqttServer.port", 1883);
        int bossThreads = config.getInt("hermitix.mqttServer.bossThreads", 1);
        int workerThreads = config.getInt("hermitix.mqttServer.workerThreads", 2);
        initNettyResources(bossThreads, workerThreads);
        // M11 鉴权：auth.users 配置非空即启用（user→password；缺省不鉴权）
        Map<String, Object> usersCfg = config.getMap("hermitix.mqttServer.auth.users");
        Map<String, String> authUsers = null;
        if (!usersCfg.isEmpty()) {
            Map<String, String> users = new java.util.LinkedHashMap<>();
            usersCfg.forEach((k, v) -> users.put(k, String.valueOf(v)));
            authUsers = users;
            log.info("MQTT 鉴权已开启: {} 个用户", authUsers.size());
        }
        this.bootstrap = new MqttServerBootstrap(port, bossGroup, workerGroup, authUsers);
    }

    @Override
    protected String profileKey() {
        return "mqttServer";
    }

    @Override
    protected String serverName() {
        return "MQTT";
    }

    @Override
    protected AbstractGroovyScriptEngine createScriptEngine() {
        return null;   // 协议层挡板：无 Groovy 脚本
    }
}
