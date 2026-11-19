package com.bb_docs.hermitix.mock.server.contract;

import java.util.List;

/**
 * 脚本可见的**文件存取**接口（M01，《12-模拟完备性与多领域扩展方案》）：
 * 以进程配置的 {@code fileRoot} 为根的受限文件读写——补「文件类交互」缺口的最小可交付
 * （对账文件、批量代发、监管报送等 T+1 批量场景：**JOB 调度 + 脚本文件 API** 组合）。
 *
 * <p>安全边界：所有路径都是**相对 fileRoot** 的；解析归一后必须仍在 fileRoot 内
 * （绝对路径 / {@code ..} 逃逸一律拒做）——zip-slip 同款判据。文件空间**进程内共享**
 * （A 组产出、B 组消费是对账场景的本意），与组隔离的会话（SessionStore）不同。
 */
public interface FileStore {

    /**
     * 列出目录下的文件名（不含子目录；目录相对 fileRoot）。
     *
     * @return 文件名列表（不排序）；目录不存在或路径非法返回空表
     */
    List<String> list(String dir);

    /** 读文本（UTF-8）；不存在或路径非法返回 null。 */
    String read(String path);

    /**
     * 写文本（UTF-8，覆盖；父目录自动创建）。
     *
     * @return false = 路径非法（逃逸 fileRoot）或写入失败
     */
    boolean write(String path, String content);

    /**
     * 追加文本（UTF-8；文件不存在等价 write）。
     *
     * @return false = 路径非法或写入失败
     */
    boolean append(String path, String content);

    /** 是否存在（文件或目录；路径非法返回 false）。 */
    boolean exists(String path);

    /**
     * 删除文件（目录须为空；路径非法返回 false）。
     *
     * @return true = 删除成功或本来就不存在
     */
    boolean delete(String path);
}
