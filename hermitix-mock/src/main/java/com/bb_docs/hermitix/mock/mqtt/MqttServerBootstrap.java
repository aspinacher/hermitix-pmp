package com.bb_docs.hermitix.mock.server.mqtt;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import io.netty.channel.ChannelPipeline;

import java.util.Map;

/**
 * MQTT 挡板的 Netty 骨架（M11）：帧解码（固定头 + 剩余长度 varint）→ 消息分发。
 * 协议层挡板（无 Groovy 脚本）——引擎传 null，与 Kafka 同口径。
 *
 * <p>**订阅表必须进程单例**（缺陷修复记录）：configurePipeline 是**每条连接**调一次
 * （基类 initChannel），store 若在此 new，跨连接扇出/retain/will 全部失效——
 * 单连接测试发现不了（各自 store 内自洽），真机双连接才暴露。故 store 提为
 * 构造期字段、configurePipeline 复用同一实例。
 */
public class MqttServerBootstrap extends AbstractNettyServerBootstrap<AbstractGroovyScriptEngine> {

    /** 订阅/retain/will 状态：**进程单例**（跨连接共享——扇出的前提）。 */
    private final MqttSubscriptionStore store = new MqttSubscriptionStore();

    /** 鉴权用户表（M11 鉴权）：user → password；**null/空 = 不鉴权**（内网联调定位）。 */
    private final Map<String, String> authUsers;

    public MqttServerBootstrap(int port,
                               io.netty.channel.EventLoopGroup bossGroup,
                               io.netty.channel.EventLoopGroup workerGroup) {
        this(port, bossGroup, workerGroup, null);
    }

    public MqttServerBootstrap(int port,
                               io.netty.channel.EventLoopGroup bossGroup,
                               io.netty.channel.EventLoopGroup workerGroup,
                               Map<String, String> authUsers) {
        super(port, null, bossGroup, workerGroup);
        this.authUsers = (authUsers == null || authUsers.isEmpty()) ? null : authUsers;
    }

    @Override
    protected void configurePipeline(ChannelPipeline pipeline) {
        pipeline.addLast(new MqttFrameDecoder());
        pipeline.addLast(new MqttServerHandler(store, authUsers));
    }

    @Override
    protected String serverName() {
        return "MQTT";
    }
}
