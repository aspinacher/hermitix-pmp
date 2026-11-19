package com.bb_docs.hermitix.mock.server.file;

import com.bb_docs.hermitix.mock.server.base.AbstractGroovyScriptEngine;
import com.bb_docs.hermitix.mock.server.base.AbstractNettyServerBootstrap;
import com.bb_docs.hermitix.mock.server.base.RootedFileStore;
import io.netty.channel.ChannelPipeline;
import io.netty.handler.codec.http.HttpObjectAggregator;
import io.netty.handler.codec.http.HttpServerCodec;

/**
 * fileServer 的 Netty 骨架（M14a）：HTTP 编解码 + 文件端点。
 * 无脚本引擎（协议层挡板）；单端口（缺省 12000）。
 */
public class FileServerBootstrap extends AbstractNettyServerBootstrap<AbstractGroovyScriptEngine> {

    private final RootedFileStore fileStore;

    public FileServerBootstrap(int port, RootedFileStore fileStore,
                               io.netty.channel.EventLoopGroup bossGroup,
                               io.netty.channel.EventLoopGroup workerGroup) {
        super(port, null, bossGroup, workerGroup);
        this.fileStore = fileStore;
    }

    @Override
    protected void configurePipeline(ChannelPipeline pipeline) {
        pipeline.addLast(new HttpServerCodec());
        pipeline.addLast(new HttpObjectAggregator(16 * 1024 * 1024));   // 对账文件可能到 MB 级
        pipeline.addLast(new FileServerHandler(fileStore));
    }

    @Override
    protected String serverName() {
        return "FileServer";
    }
}
