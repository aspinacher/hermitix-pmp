package com.bb_docs.hermitix.orbit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 单测的**临时目录**统一入口。
 *
 * <p><b>为什么不用 {@code Files.createTempDirectory}</b>：那会把目录建在**系统临时目录**
 * （Windows 上是 {@code C:\Users\<用户>\AppData\Local\Temp}），而 JUnit 不会替我们清理它——
 * 每跑一次全量测试就在那儿留一批目录。实测一次全量跑下来能堆到**十几 GB / 十几万个目录**，
 * 把 C 盘塞满、并让 JVM 起不来（{@code JNI_CreateJavaVM failed}：提交额度被临时目录的
 * 索引项吃光），进而拖垮 IDE 与系统。</p>
 *
 * <p>故统一落在 {@code target/test-tmp/<前缀>-<随机数>}：</p>
 * <ul>
 *   <li><b>可重建</b>——本地产物目录，随手可清（CLAUDE.md 第 13 条）；</li>
 *   <li><b>不占 C 盘</b>——在 D 盘的仓库里；</li>
 *   <li><b>一次清空</b>——{@code target/} 整个被 {@code mvn clean} 带走，不用逐个删。</li>
 * </ul>
 *
 * <p>用法：把原来的 {@code Files.createTempDirectory("xxx-test")} 换成
 * {@code TestTemp.dir("xxx-test")}。</p>
 *
 * @author aspinacher
 * @since 2026-11-07
 */
public final class TestTemp {

    /** 临时目录的根（相对仓库根）。 */
    private static final String ROOT = "target/test-tmp";

    private TestTemp() {
    }

    /**
     * 建一个临时目录（落在 {@code target/test-tmp/} 下，不落系统临时目录）。
     *
     * @param prefix 目录名前缀（如 {@code "board-import-test"}），便于人工认出来源
     * @return 新建的目录
     */
    public static Path dir(String prefix) {
        try {
            Path root = Path.of(ROOT);
            Files.createDirectories(root);
            // 绝对路径返回（P2 数据层迁移）：h2 2.x 拒绝 jdbc:h2 URL 里的隐式相对路径，
            // 而 173 个测试的 h2 URL 由本方法返回的目录拼出——单点转绝对，全部修复。
            return Files.createTempDirectory(root.toAbsolutePath(), prefix + "-");
        } catch (IOException ex) {
            throw new UncheckedIOException("建临时目录失败：" + prefix, ex);
        }
    }
}
