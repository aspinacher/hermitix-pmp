package com.bb_docs.hermitix.seed.spi;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * 输出后处理（docs/32 MDU-5，公共件之三）：批次产物写完后的变换——
 * 校验文件、打包、加密、投递都是它的实例。
 *
 * <p>在脚本里挂在输出端上：{@code post: [[type: "checksum"], [type: "zip"]]}，
 * 顺序即执行顺序；前一个产生的文件会进入下一个的处理范围（链式）。
 *
 * <p>两条硬约束（docs/32 §2 复现性红线）：
 * <ul>
 *   <li>**确定性**：产物必须逐字节可复现（同种子重跑 zip 的字节也要一致）——
 *       时间戳、排序、压缩级别都不许引入不确定性；</li>
 *   <li>**只增不删**：返回**新增**的文件清单，登记进运行清单交由 verify 核验；
 *       不许改写或删除已登记的产物。</li>
 * </ul>
 *
 * <p>⚠️ **当前只有内置两个实例被装配**（checksum / zip，见
 * {@code service.PostProcessors}）：第三方 PostProcessor 的插件装载接线
 * 尚未开通（插件体系现仅 Generator / Sink 两类 SPI 可用，见 docs/26），
 * 实现本接口不会被装载——先在 docs/26 登记，再动 PluginLoader。
 */
public interface PostProcessor {

    /** 处理类型标识，如 {@code "checksum"} / {@code "zip"}。 */
    String type();

    /**
     * 处理一批产物。
     *
     * @param batchDir  本批次目录（新文件应落在其中）
     * @param artifacts 本输出端当前的产物（含此前处理器新增的）
     * @param options   脚本里本项 post 的声明（如 {@code [type: "checksum", algorithm: "SHA-256"]}）
     * @return **新增**的文件（调用方负责登记进运行清单）
     */
    List<Path> process(Path batchDir, List<Path> artifacts, Map<String, Object> options);
}
