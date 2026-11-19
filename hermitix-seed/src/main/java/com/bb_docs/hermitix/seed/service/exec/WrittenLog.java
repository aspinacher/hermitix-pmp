package com.bb_docs.hermitix.seed.service.exec;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 本节点**实际写出过**的产物路径（见 docs/30 §8）。
 *
 * <p>存在的唯一理由是给 {@code ExecNodeServer} 的 artifacts 端点做白名单：
 * 那个端点要读文件，若不限定在「自己写过的」范围内，就成了远程任意文件读取口子。
 *
 * <p>用 {@link ConcurrentHashMap} 而不是 {@code Collections.synchronizedSet}：
 * 执行节点用固定线程池并发写产物，登记时机与读端点并发。
 */
final class WrittenLog {

    private final Set<String> paths = ConcurrentHashMap.newKeySet();

    /** 登记一个已落盘的产物（路径取规范化绝对路径，避免 {@code ./a} 与 {@code a} 算两个）。 */
    void record(java.nio.file.Path path) {
        paths.add(path.toAbsolutePath().normalize().toString());
    }

    boolean contains(java.nio.file.Path path) {
        return paths.contains(path.toAbsolutePath().normalize().toString());
    }

    int size() {
        return paths.size();
    }
}
