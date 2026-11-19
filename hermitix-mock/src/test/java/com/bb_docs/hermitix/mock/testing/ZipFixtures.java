package com.bb_docs.hermitix.mock.server.testing;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 交易组 zip 的测试夹具：把解压目录压成 {@code <group>.zip}，喂给引擎的热加载。
 *
 * <p>为什么抽出来：这套代码曾在 **18 个测试类**里各写一份（合计 271 行），
 * 逐行核对后那些"复制粘贴"分成三类——
 * <ul>
 *   <li><b>按交易打包</b>（11 处语义同义）：只打 {@code txNames} 列出的交易目录，
 *       用于「只想让某几个交易进包」的场景；</li>
 *   <li><b>整组打包</b>（6 处）：打 group 目录下全部内容；</li>
 *   <li><b>硬编码组名</b>（1 处特例）：{@code zipGroup(root)} 内部写死 "g"。</li>
 * </ul>
 * 前两类是真实存在的两种需求，故给两个方法而不是一个"带开关的"；
 * 第三类只是懒得传参，改为 {@link #zipGroupAll(Path, String) zipGroupAll(root, "g")}，
 * 构造意图不变。
 *
 * <p>两个方法都**删掉旧 zip 再重建**（{@code deleteIfExists}）——夹具要可重复调用，
 * 否则同一测试里第二次调用会往旧 zip 里追加条目。
 */
public final class ZipFixtures {

    private ZipFixtures() {
    }

    /**
     * 只把 {@code txNames} 指定的交易目录打进 {@code <group>.zip}。
     *
     * <p>zip 内路径相对 group 根（{@code ping/main.groovy} 而不是
     * {@code group/ping/main.groovy}）——与引擎解压后的目录形态一致。
     */
    public static void zipGroup(Path root, String group, String... txNames) throws IOException {
        Path zip = root.resolve(group + ".zip");
        Files.deleteIfExists(zip);
        try (var zf = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (String tx : txNames) {
                Path txDir = root.resolve(group).resolve(tx);
                try (var walk = Files.walk(txDir)) {
                    for (Path f : walk.filter(Files::isRegularFile).toList()) {
                        zf.putNextEntry(new ZipEntry(
                            root.resolve(group).relativize(f).toString().replace('\\', '/')));
                        zf.write(Files.readAllBytes(f));
                        zf.closeEntry();
                    }
                }
            }
        }
    }

    /**
     * 把 {@code 路径 -> 文本内容} 的映射写成一个 zip（**内容由调用方给**，不读磁盘）。
     *
     * <p>与上面两个的分工：{@link #zipGroup} / {@link #zipGroupAll} 是把**磁盘上已存在的目录**
     * 打成 zip（喂给引擎的热加载）；本方法是**从零造** zip——常用于声明式交易的夹具
     * （那几个 yaml/text 内容就写在测试里，不必先落盘再打包）。
     *
     * <p>曾在 4 个测试类里各写一份且逐字相同（逐行核对 sha 一致，各 9 行）。
     */
    public static void zip(Path zip, java.util.Map<String, String> files) throws IOException {
        try (var zos = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (var e : files.entrySet()) {
                zos.putNextEntry(new ZipEntry(e.getKey()));
                zos.write(e.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zos.closeEntry();
            }
        }
    }

    /**
     * 把 {@code <group>/} 下**全部**文件打进 {@code <group>.zip}（含子目录）。
     *
     * <p>与 {@link #zipGroup(Path, String, String...)} 的区别只在这一句：
     * 那个按交易目录逐个 walk，这个对整个 group 目录 walk。
     */
    public static void zipGroupAll(Path root, String group) throws IOException {
        Path zip = root.resolve(group + ".zip");
        Files.deleteIfExists(zip);
        try (var zf = new ZipOutputStream(Files.newOutputStream(zip))) {
            try (var walk = Files.walk(root.resolve(group))) {
                for (Path f : walk.filter(Files::isRegularFile).toList()) {
                    zf.putNextEntry(new ZipEntry(
                        root.resolve(group).relativize(f).toString().replace('\\', '/')));
                    zf.write(Files.readAllBytes(f));
                    zf.closeEntry();
                }
            }
        }
    }
}
