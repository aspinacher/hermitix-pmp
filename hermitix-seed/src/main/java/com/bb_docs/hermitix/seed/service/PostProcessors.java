package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.plugin.builtin.post.AesEncryptPostProcessor;
import com.bb_docs.hermitix.seed.plugin.builtin.post.ChecksumPostProcessor;
import com.bb_docs.hermitix.seed.plugin.builtin.post.SftpDeliveryPostProcessor;
import com.bb_docs.hermitix.seed.plugin.builtin.post.ZipPostProcessor;
import com.bb_docs.hermitix.seed.spi.PostProcessor;

import java.util.Map;
import java.util.Set;

/**
 * 输出后处理注册表（docs/32 MDU-5）：内置 checksum 与 zip 两个实例。
 *
 * <p>**刻意不走 PluginLoader**：插件装载当前只接线 Generator / Sink 两类 SPI
 * （见 docs/26 的边界登记），PostProcessor 若塞进 builtin.json 会被
 * 「入口未实现已知 SPI」跳过。等 docs/26 拍板「第三方 PostProcessor 装载」后，
 * 再把这里换成经 PluginLoader 的装配——本类就是那时的唯一改动点。
 */
public final class PostProcessors {

    private static final Map<String, PostProcessor> BUILTINS = Map.of(
            new ChecksumPostProcessor().type(), new ChecksumPostProcessor(),
            new ZipPostProcessor().type(), new ZipPostProcessor(),
            new AesEncryptPostProcessor().type(), new AesEncryptPostProcessor(),
            new SftpDeliveryPostProcessor().type(), new SftpDeliveryPostProcessor());

    private PostProcessors() {
    }

    /** 按类型取处理器；没有返回 null（调用方报「未注册」并附内置清单）。 */
    public static PostProcessor byType(String type) {
        return type == null ? null : BUILTINS.get(type.trim());
    }

    /** 内置类型清单（报错指路用）。 */
    public static Set<String> types() {
        return BUILTINS.keySet();
    }
}
