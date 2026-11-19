package com.bb_docs.hermitix.seed.spi;

import com.bb_docs.hermitix.seed.spi.model.ParamSpec;

import java.nio.file.Path;
import java.util.List;

/** 输出端插件：把行数据落到某处（定长文件 / 数据库 / Excel / PDF / 图片 …）。 */
public interface Sink {

    /** 输出端标识，如 {@code "fixed-file"} / {@code "jdbc"}。 */
    String type();

    /** 建目标、写文件头/建连接等。 */
    void open(SinkContext ctx);

    /** 写一行。 */
    void write(RowData row);

    /** 批量刷盘/提交。默认无操作。 */
    default void flush() {
    }

    /** 写文件尾、提交事务、关闭资源。 */
    void close();

    /**
     * 本输出端**实际产出**的文件（供运行清单与核验）。
     *
     * <p>默认空——例如数据库输出端并不落文件。内核据此登记产出，不再假设「每个输出端都产文件」。
     * 需在 {@link #close()} 之后调用。
     */
    default List<Path> artifacts() {
        return List.of();
    }

    /**
     * 自描述可配置参数。
     *
     * <p>⚠️ **目前没有调用方**：GUI/Web 只按 {@link Generator#params()} 为
     * *字段*生成表单，输出端参数在界上一律不可配（见 docs/26 §13.1）。
     * 实现它不会报错，也不会有任何效果——请直接按 {@link SinkContext#options()}
     * 读取。保留它是为将来接线预留。
     */
    default List<ParamSpec> params() {
        return List.of();
    }
}
