package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.kernel.DictRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 字典装载：relative 路径基于**工作区**解析，而不是进程当前目录。
 *
 * <p>早先 {@code Path.of(def.path())} 等于按 CWD 解析——同一条命令换个目录启动就
 * 「无法读取字典文件」。实测：{@code preview} 在工作区目录下成功、在别处失败，
 * 而 `-w` 明明已经传了工作区。字典路径和脚本路径一样是工作区内的资源。
 */
class DictLoaderTest {

    private static final String SCRIPT = """
            dict("机构号") {
                from "file"
                path "dicts.csv"
            }
            dataset("客户") {
                rows 3
                field "机构号", type: "dict", dict: "机构号"
            }
            """;

    private static Path workspace(Path dir) throws Exception {
        Files.writeString(dir.resolve("dicts.csv"), "0012,某支行\n0013,另一支行\n\n0014,第三支行\n",
                StandardCharsets.UTF_8);
        Path script = dir.resolve("d.groovy");
        Files.writeString(script, SCRIPT, StandardCharsets.UTF_8);
        return script;
    }

    @Test
    void resolvesRelativeDictPathAgainstWorkspace(@TempDir Path dir) throws Exception {
        Path script = workspace(dir);
        DictRegistry registry = DictLoader.load(
                new com.bb_docs.hermitix.seed.script.ScriptLoader().load(script).dicts(), dir);

        // 空行被跳过；每行取逗号前第一段
        assertEquals(List.of("0012", "0013", "0014"), registry.values("机构号"));
    }

    /** 关键回归：解析基准是**传入的工作区**，与进程 CWD 无关。 */
    @Test
    void doesNotDependOnProcessWorkingDirectory(@TempDir Path dir) throws Exception {
        Path script = workspace(dir);
        var defs = new com.bb_docs.hermitix.seed.script.ScriptLoader().load(script).dicts();

        // 在别的目录里当 CWD 也应成功（基准是 dir，不是 "."）
        String previous = System.getProperty("user.dir");
        Path elsewhere = Files.createTempDirectory(" elsewhere ".trim());
        try {
            System.setProperty("user.dir", elsewhere.toString());
            DictRegistry registry = DictLoader.load(defs, dir);
            assertEquals(List.of("0012", "0013", "0014"), registry.values("机构号"));
        } finally {
            System.setProperty("user.dir", previous);
        }
    }

    /** 绝对路径仍按绝对路径用，不被工作区改写。 */
    @Test
    void absoluteDictPathIsHonoured(@TempDir Path dir) throws Exception {
        Path dictFile = Files.createTempFile("abs-dict", ".csv");
        Files.writeString(dictFile, "A,甲\nB,乙\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("d.groovy");
        Files.writeString(script, """
                dict("代码") {
                    from "file"
                    path "%s"
                }
                dataset("t") { rows 1 }
                """.formatted(dictFile.toString().replace("\\", "\\\\")), StandardCharsets.UTF_8);

        DictRegistry registry = DictLoader.load(
                new com.bb_docs.hermitix.seed.script.ScriptLoader().load(script).dicts(), dir);
        assertEquals(List.of("A", "B"), registry.values("代码"));
    }

    @Test
    void missingDictFileReportsWorkspaceContext() {
        var def = com.bb_docs.hermitix.seed.spi.model.DictDef.file("缺失", "没有这个文件.csv");
        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> DictLoader.load(List.of(def), Path.of(".")));
        assertTrue(ex.getMessage() != null && ex.getMessage().contains("没有这个文件.csv"),
                "报错应带上路径：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("工作区"),
                "报错应说明基于哪个工作区解析：" + ex.getMessage());
    }

    /**
     * 关键回归：工作区配 {@code encoding: GBK} 时，GBK 字典文件必须能读。
     *
     * <p>早先 {@code readFile} 硬编码 UTF-8，GBK 字节直接抛
     * {@code MalformedInputException}，而报错只说「无法读取字典文件」——
     * 既不说编码不符、也不说该用什么，用户无从下手（实测复现）。
     */
    @Test
    void gbkWorkspaceReadsGbkDictFile(@TempDir Path dir) throws Exception {
        Path dict = dir.resolve("cities.csv");
        Files.write(dict, "北京,首都\n上海,沪\n广州,穗\n".getBytes(
                java.nio.charset.Charset.forName("GBK")));

        var defs = List.of(com.bb_docs.hermitix.seed.spi.model.DictDef.file("城市", "cities.csv"));
        DictRegistry registry = DictLoader.load(defs, dir,
                java.nio.charset.Charset.forName("GBK"));

        assertEquals(List.of("北京", "上海", "广州"), registry.values("城市"));
    }

    /** 同一份 GBK 文件按 UTF-8 解必须炸——否则上面的测试可能是空转。 */
    @Test
    void gbkDictFileRejectsUtf8Decoding(@TempDir Path dir) throws Exception {
        Path dict = dir.resolve("cities.csv");
        Files.write(dict, "北京\n上海\n".getBytes(java.nio.charset.Charset.forName("GBK")));
        var defs = List.of(com.bb_docs.hermitix.seed.spi.model.DictDef.file("城市", "cities.csv"));

        RuntimeException ex = assertThrows(RuntimeException.class,
                () -> DictLoader.load(defs, dir, java.nio.charset.StandardCharsets.UTF_8));
        // 报错要点明「按什么解码」，别让用户自己猜是编码问题
        assertTrue(ex.getMessage().contains("UTF-8"),
                "报错应说明按什么字符集解码：" + ex.getMessage());
    }

    /** inline 字典不碰文件系统。 */
    @Test
    void inlineDictNeedsNoFile() {
        DictRegistry registry = DictLoader.load(
                List.of(com.bb_docs.hermitix.seed.spi.model.DictDef.inline("等级",
                        List.of("金卡", "银卡"))), Path.of("."));
        assertEquals(List.of("金卡", "银卡"), registry.values("等级"));
    }
}
