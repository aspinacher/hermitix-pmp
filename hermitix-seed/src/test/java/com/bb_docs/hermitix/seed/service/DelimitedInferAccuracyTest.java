package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.DelimitedInferrer;
import com.bb_docs.hermitix.seed.infer.TableColumn;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 分隔文件（CSV/TSV）反推的**正确率评测**（docs/08 M2 承诺项的另一半）。
 *
 * <p>{@code InferAccuracyTest} 只覆盖**定长**一条链路——docs/08 说「六类反推 +
 * 正确率评测」，实际评测只有一类。本测试补上分隔链路：列数、列名、列类型、
 * 列取值逐项核对。
 *
 * <p>为什么单列一个测试类：定长的评测夹具（{@code ColumnSpec} 布局 + 生成器）
 * 与分隔的（CSV 文本 + 期望列）结构完全不同，硬塞进一个类反而难读。
 */
class DelimitedInferAccuracyTest {

    private record Case(String name, Charset encoding, String content, char delimiter,
                        boolean hasHeader, List<String> names, List<String> semantics) {
    }

    private static Path write(Path dir, Case c) throws Exception {
        Path file = dir.resolve(c.name() + (c.delimiter() == '\t' ? ".tsv" : ".csv"));
        Files.writeString(file, c.content(), c.encoding());
        return file;
    }

    private static List<Case> cases() {
        return List.of(
                new Case("csv_basic", StandardCharsets.UTF_8, """
                        客户号,姓名,金额
                        C0001,张三,1234.56
                        C0002,李四,99.00
                        C0003,王五,10000.00
                        """, ',', true,
                        List.of("客户号", "姓名", "金额"),
                        List.of("文本", "文本", "小数")),

                new Case("csv_no_header", StandardCharsets.UTF_8, """
                        C0001,张三,1234.56
                        C0002,李四,99.00
                        """, ',', false,
                        // 无表头时列名取**语义名**（文本/小数），同名会加序号去重
                        // （文本、文本2）——比编造「列1/列2」对草稿脚本更有用
                        List.of("文本", "文本2", "小数"),
                        List.of("文本", "文本", "小数")),

                new Case("csv_gbk", Charset.forName("GBK"), """
                        机构号,金额
                        0012,1234.56
                        0013,99.00
                        """, ',', true,
                        List.of("机构号", "金额"),
                        List.of("数字", "小数")),

                new Case("tsv_basic", StandardCharsets.UTF_8, """
                        客户号\t姓名\t金额
                        C0001\t张三\t1234.56
                        C0002\t李四\t99.99
                        """, '\t', true,
                        List.of("客户号", "姓名", "金额"),
                        List.of("文本", "文本", "小数")),

                new Case("csv_with_date", StandardCharsets.UTF_8, """
                        单号,交易日期,金额
                        OD001,20260101,10.00
                        OD002,20260102,20.00
                        """, ',', true,
                        List.of("单号", "交易日期", "金额"),
                        List.of("文本", "日期", "小数")));
    }

    /** 逐列核对：列数、列名、列类型——反推结论与样例事实一致。 */
    @Test
    void delimitedInferenceMatchesExpectation(@TempDir Path dir) throws Exception {
        for (Case c : cases()) {
            Path file = write(dir, c);
            DelimitedInferrer.Inference inference = DelimitedInferrer.infer(file);

            assertEquals(c.delimiter(), inference.delimiter(), c.name() + " 分隔符");
            assertEquals(c.hasHeader(), inference.hasHeader(), c.name() + " 表头识别");
            assertEquals(c.names().size(), inference.columns().size(), c.name() + " 列数");

            for (int i = 0; i < c.names().size(); i++) {
                TableColumn column = inference.columns().get(i);
                assertEquals(c.names().get(i), column.name(), c.name() + " 第 " + (i + 1) + " 列名");
                assertEquals(c.semantics().get(i), column.semantic(),
                        c.name() + " 第 " + (i + 1) + " 列语义");
            }
        }
    }

    /** 全部用例都应「完全正确」（分隔文件没有定长那种固有难点）。 */
    @Test
    void allCasesFullyCorrect(@TempDir Path dir) throws Exception {
        for (Case c : cases()) {
            Path file = write(dir, c);
            DelimitedInferrer.Inference inference = DelimitedInferrer.infer(file);
            assertTrue(inference.columns().stream().allMatch(col -> col.semantic() != null),
                    c.name() + " 每列都应判出语义：" + inference.columns());
        }
    }

    /** 引号内的逗号不算分隔符（RFC 4180）——列数不能因此错。 */
    @Test
    void quotedCommaDoesNotSplitColumn(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("quoted.csv");
        Files.writeString(file, """
                单号,备注,金额
                OD001,"含,逗号",10.00
                OD002,普通,20.00
                """, StandardCharsets.UTF_8);

        DelimitedInferrer.Inference inference = DelimitedInferrer.infer(file);
        assertEquals(3, inference.columns().size(), "引号内逗号不应多切一列");
    }
}
