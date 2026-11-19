package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.DelimitedInferrer;
import com.bb_docs.hermitix.seed.infer.DraftScript;
import com.bb_docs.hermitix.seed.infer.TableColumn;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 分隔文件（CSV/TSV）反推。 */
class DelimitedInferTest {

    private static final String CSV = """
            客户号,姓名,年龄,金额,开户日期
            C0001,张三,28,1234.56,20260101
            C0002,李四,35,99.00,20260215
            C0003,王五,41,10000.00,20260320
            """;

    @Test
    void infersCsvWithHeader(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("sample.csv");
        Files.writeString(csv, CSV, StandardCharsets.UTF_8);

        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(csv);
        assertEquals(',', inference.delimiter());
        assertTrue(inference.hasHeader(), "首行全非数字且后续有数字列，应判为表头");
        assertEquals(List.of("客户号", "姓名", "年龄", "金额", "开户日期"),
                inference.columns().stream().map(TableColumn::name).toList());
        assertEquals("str", inference.columns().get(1).generator(), "姓名应为文本");
        assertEquals("int", inference.columns().get(2).generator(), "年龄应为整数");
        assertEquals("decimal", inference.columns().get(3).generator(), "金额应为小数");
        assertEquals("date", inference.columns().get(4).generator(), "开户日期应为日期");
    }

    @Test
    void infersTabDelimitedWithoutHeader(@TempDir Path dir) throws Exception {
        Path tsv = dir.resolve("sample.tsv");
        Files.writeString(tsv, "1\ta\n2\tb\n3\tc\n", StandardCharsets.UTF_8);

        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(tsv);
        assertEquals('\t', inference.delimiter());
        assertFalse(inference.hasHeader(), "首行含数字，应判为无表头");
        assertEquals(2, inference.columns().size());
        assertEquals("int", inference.columns().get(0).generator());
        assertEquals("str", inference.columns().get(1).generator());
    }

    /**
     * **纯文本** CSV 也要能判出表头。
     *
     * <p>早先规则要求「至少有一列数据全部是数字」才算表头，于是姓名/城市/状态这类
     * 没有任何数字列的文件**恒判为无表头**——真正的列名被丢掉，
     * 反推出 {@code 文本/文本2/文本3}。导出的人员表、状态表都很常见。
     */
    @Test
    void infersTextOnlyCsvHeader(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("text.csv");
        Files.writeString(csv, String.join("\n",
                "custNo,name,city",
                "C001,张三,beijing",
                "C002,李四,shanghai",
                "C003,王五,hangzhou") + "\n", StandardCharsets.UTF_8);

        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(csv);
        assertTrue(inference.hasHeader(), "首行是字段名，尽管没有任何数字列");
        assertEquals(List.of("custNo", "name", "city"),
                inference.columns().stream().map(TableColumn::name).toList(),
                "列名应取首行，而不是 文本/文本2/文本3");
    }

    /** 中文表头且无数字列：不靠「标识符兜底」，而是靠「首行与数据形态不同」判不出 → 保守判无表头。 */
    @Test
    void chineseTextOnlyHeaderStaysConservative(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("cn.csv");
        Files.writeString(csv, String.join("\n",
                "姓名,城市,状态",
                "张三,北京,正常",
                "李四,上海,冻结",
                "王五,杭州,正常") + "\n", StandardCharsets.UTF_8);

        // 中文表头无法用「英文字段名」规则识别，且无数字列可依——
        // 宁可得不出表头，也不能把第一行数据当字段名丢掉。
        assertFalse(DelimitedInferrer.infer(csv).hasHeader(),
                "认不出时应保守判无表头（把数据当表头代价更高）");
    }

    /**
     * 落单引号的行为**记录在案**（当前实现的取舍）。
     *
     * <p>试过改成「只有字段开头的引号才开引号模式」以更宽松，实测是**回退**：
     * <pre>
     * 行        C001,note "quoted, tail
     * 现实现      2 段  → 逗号在引号内被保护，行列数一致，反推成功
     * 改后        3 段  → 逗号把行切开，与其它行列数不一致，判「无法识别分隔符」
     * </pre>
     * 也就是说：引号一旦开错，现有实现的做法是「把剩下的都吞进引号里」，
     * 这在**整份文件都是这种形态**时反而保住了列数一致性。
     *
     * <p>真正干净的做法是引号配对校验 + 按行统计哪种切分列数最稳，属于额外复杂度；
     * 当前够用，故只在此记录行为，不锁死实现。
     */
    @Test
    void unpairedQuoteBehaviourIsDocumented(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("dirty.csv");
        Files.writeString(csv, String.join("\n",
                "custNo,name",
                "C001,note \"quoted, tail",
                "C002,plain",
                "C003,other") + "\n", StandardCharsets.UTF_8);

        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(csv);
        assertEquals(',', inference.delimiter(), "落单引号所在的文件仍应能识别出分隔符");
        assertEquals(2, inference.columns().size(),
                "逗号被引号保护 → 2 列（这是当前实现的取舍，见方法注释）");
    }

    /** 正常的引号包裹与 {@code ""} 转义仍须照旧工作。 */
    @Test
    void stillHandlesProperQuoting(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("quoted.csv");
        Files.writeString(csv, String.join("\n",
                "id,text,flag",
                "C001,\"a,b\",1",
                "C002,\"say \"\"hi\"\"\",2",
                "C003,plain,3") + "\n", StandardCharsets.UTF_8);

        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(csv);
        assertEquals(',', inference.delimiter());
        assertEquals(3, inference.columns().size(), "引号内的分隔符不该算作列分隔");
    }

    @Test
    void csvDraftIsLoadable(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("sample.csv");
        Files.writeString(csv, CSV, StandardCharsets.UTF_8);
        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(csv);

        Path draft = dir.resolve("draft.groovy");
        Files.writeString(draft, DraftScript.delimited(inference), StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(draft);
        assertEquals(5, def.entities().get(0).fields().size(), "草稿应可被加载");
        assertEquals("csv", def.entities().get(0).outputs().get(0).sink());
    }

    /**
     * 只有 1 行的样例必须**明确报错**，不能默默当成无表头的数据行。
     *
     * <p>实测：{@code "a,b,c"} 单行样例原先被判为「无表头」，列名变成
     * 文本/文本2/文本3——真正的列名 a/b/c 被丢掉，且不报任何错。
     */
    @Test
    void singleRowSampleFailsInsteadOfLosingColumnNames(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("one.csv");
        Files.writeString(csv, "a,b,c\n", StandardCharsets.UTF_8);

        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> DelimitedInferrer.infer(csv));
        assertTrue(ex.getMessage().contains("1 行"), ex.getMessage());
    }

    /** 空文件要报错。 */
    @Test
    void emptySampleFails(@TempDir Path dir) throws Exception {
        Path empty = dir.resolve("empty.csv");
        Files.writeString(empty, "\n\n", StandardCharsets.UTF_8);
        assertThrows(IllegalArgumentException.class, () -> DelimitedInferrer.infer(empty));
    }

    /**
     * 引号内含**换行**的 CSV 必须能推断。
     *
     * <p>Excel 导出的「备注」列常含换行（RFC 4180 合法）。此前按**物理换行**切记录，
     * 一条记录被切成几段、各段字段数不一，于是 {@code detectDelimiter} 判逗号
     * 「不 consistent」，整个文件被报成「无法识别分隔符」——连最普通的逗号分隔都推不出来。
     *
     * <p>既有 {@link #stillHandlesProperQuoting} 只覆盖**单行内**的引号逗号，
     * 覆盖不到这条路径（实测复现后才补）。
     */
    @Test
    void infersCsvWithNewlineInsideQuotedCell(@TempDir Path dir) throws Exception {
        Path csv = dir.resolve("multiline.csv");
        Files.writeString(csv, String.join("\n",
                "orderNo,customer,note",
                "OD0001,张三,\"第一行",
                "第二行\"",
                "OD0002,李四,\"甲",
                "乙\"") + "\n", StandardCharsets.UTF_8);

        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(csv);
        assertEquals(',', inference.delimiter(), "含多行单元格的 CSV 也应能认出逗号");
        assertEquals(List.of("orderNo", "customer", "note"),
                inference.columns().stream().map(TableColumn::name).toList(),
                "应还原成 3 列，不能被引号内的换行撑出更多列");
    }
}
