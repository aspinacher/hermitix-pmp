package com.bb_docs.hermitix.mock.server.kafka;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;

/**
 * Kafka 查询端点 Bootstrap（M03c）：HTTP 读侧（/__kafka/*）。
 * 与协议端口分离（默认 +1），互不影响。
 */
public class KafkaQueryBootstrap extends AbstractNettyServerBootstrap<AbstractGroovyScriptEngine> {

    private final KafkaMessageStore store;
    private final KafkaOffsetStore offsets;

    public KafkaQueryBootstrap(int port, KafkaMessageStore store, KafkaOffsetStore offsets,
                               io.netty.channel.EventLoopGroup bossGroup,
                               io.netty.channel.EventLoopGroup workerGroup) {
        super(port, null, bossGroup, workerGroup);
        this.store = store;
        this.offsets = offsets;
    }

    @Override
    protected void configurePipeline(ChannelPipeline pipeline) {
        pipeline.addLast(new HttpServerCodec());
        pipeline.addLast(new HttpObjectAggregator(65536));
        pipeline.addLast(new KafkaQueryHandler(store, offsets));
    }

    @Override
    protected String serverName() {
        return "Kafka-Query";
    }
}
