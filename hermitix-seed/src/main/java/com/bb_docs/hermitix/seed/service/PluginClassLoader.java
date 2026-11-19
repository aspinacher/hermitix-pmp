package com.bb_docs.hermitix.seed.service;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.Map;

/**
 * 插件类加载器：**把插件 JAR 读进内存**后按字节定义类（见 docs/06 §5）。
 *
 * <p>为什么不直接用 {@code URLClassLoader}：它会长久持有 JAR 的文件句柄，导致
 * **Windows 上无法删除/替换已加载的插件 JAR**——卸载插件、覆盖升级都会失败，
 * 热重载形同虚设（这是实测发现的）。改为从内存字节定义类后，JAR 读完即释放。
 *
 * <p>代价：插件 JAR 会常驻内存。插件通常很小，可接受；超大插件需另设策略（未做）。
 */
final class PluginClassLoader extends ClassLoader {

    private final Map<String, byte[]> entries;

    PluginClassLoader(ClassLoader parent, Map<String, byte[]> entries) {
        super(parent);
        this.entries = entries;
    }

    @Override
    protected Class<?> findClass(String name) throws ClassNotFoundException {
        byte[] bytes = entries.get(name.replace('.', '/') + ".class");
        if (bytes == null) {
            throw new ClassNotFoundException(name);
        }
        return defineClass(name, bytes, 0, bytes.length);
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        byte[] bytes = entries.get(name);
        return bytes != null ? new ByteArrayInputStream(bytes) : super.getResourceAsStream(name);
    }
}
