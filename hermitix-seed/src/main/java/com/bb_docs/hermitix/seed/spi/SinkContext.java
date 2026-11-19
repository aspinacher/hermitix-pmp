package com.bb_docs.hermitix.seed.spi;

import java.nio.charset.Charset;
import java.nio.file.Path;
import java.util.Map;

/** 输出上下文：传给 {@link Sink#open}。 */
public interface SinkContext {

    /** 解析后的目标路径（命名模板已展开，落在 outputRoot 之下）。 */
    Path target();

    /** 输出编码。 */
    Charset encoding();

    /** 输出配置项（含 {@code output} 的 options，如布局、分片）。 */
    Map<String, Object> options();

    /**
     * 工作区目录（**绝对路径**）：模板、字典等工作区资源相对它解析。
     *
     * <p>随 {@code Task.dictBase} 过网——执行节点上拿到的也是控制节点的工作区，
     * 不会变成执行进程的当前目录。默认 {@code null}（历史测试桩未提供）；
     * **需要它的输出端**（template/word 等）必须对 null 显式报错，不许静默当空目录。
     */
    default Path base() {
        return null;
    }
}
