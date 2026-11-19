package com.bb_docs.hermitix.mock.server.kafka;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.LengthFieldBasedFrameDecoder;

/**
 * Kafka 挡板的 Netty 骨架（M03a）：LengthFieldBasedFrameDecoder 按帧长切分
 * （Kafka 帧 = int32 size + payload），业务分发在 {@link KafkaServerHandler}。
 *
 * <p>M03c 起 store/offsets/groups 由 **Starter 创建并共享**给协议端口与查询端口
 * （两个 bootstrap 看到同一份数据，查询端点才有意义）。
 */
public class KafkaServerBootstrap extends AbstractNettyServerBootstrap<AbstractGroovyScriptEngine> {

    private static final int MAX_FRAME = 1024 * 1024;

    private final KafkaMessageStore store;
    private final KafkaOffsetStore offsets;
    private final KafkaGroupStore groups;

    public KafkaServerBootstrap(int port, KafkaMessageStore store, KafkaOffsetStore offsets,
                                KafkaGroupStore groups,
                                io.netty.channel.EventLoopGroup bossGroup,
                                io.netty.channel.EventLoopGroup workerGroup) {
        super(port, null, bossGroup, workerGroup);
        this.store = store;
        this.offsets = offsets;
        this.groups = groups;
    }

    @Override
    protected void configurePipeline(ChannelPipeline pipeline) {
        pipeline.addLast(new LengthFieldBasedFrameDecoder(MAX_FRAME, 0, 4, 0, 4));
        pipeline.addLast(new KafkaServerHandler(store, offsets, groups));
    }

    @Override
    protected String serverName() {
        return "Kafka";
    }
}
