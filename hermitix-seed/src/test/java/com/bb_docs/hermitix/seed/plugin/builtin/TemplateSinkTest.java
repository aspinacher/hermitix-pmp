package com.bb_docs.hermitix.seed.plugin.builtin;

import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.service.DefaultPlugins;
import com.bb_docs.hermitix.seed.service.Replayer;
import com.bb_docs.hermitix.seed.service.RunOptions;
import com.bb_docs.hermitix.seed.service.RunService;
import com.bb_docs.hermitix.seed.service.Verifier;
import com.bb_docs.hermitix.seed.service.WorkspaceConfig;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 报文模板输出端（docs/31 #13/#14、docs/32 MDU-7）。
 *
 * <p>两个**实跑黄金样本**：MT940（结构样本）与 CAMT.053（XML 黄金样本）；
 * 外加文件模板（区域标记）与 L3：正文含 {date:} 的模板复现
 * （Replayer 复用原清单 generatedAt）。
 */
class TemplateSinkTest {

    private static final char AMP = (char) 38;

    private static Path runToBatch(@TempDir Path dir, String scriptBody,
                                   Map<String, String> params) throws Exception {
        Files.writeString(dir.resolve("hermitix-seed.yaml"), "encoding: UTF-8\n", StandardCharsets.UTF_8);
        Path script = dir.resolve("订单造数.groovy");
        Files.writeString(script, scriptBody, StandardCharsets.UTF_8);
        WorkspaceConfig config = WorkspaceConfig.load(dir);
        ScriptDef def = config.apply(new ScriptLoader().load(script));
        var result = new RunService(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .run(def, new RunOptions(params, 1L, dir.resolve(config.outputRoot()),
                        config.batchPattern(), LocalDateTime.now(), script.toString(),
                        null, config.defaultEncoding()));
        return result.batchDir();
    }

    private static String artifactOf(Path batchDir, String fileName) throws Exception {
        try (var walk = Files.walk(batchDir)) {
            return Files.readString(
                    walk.filter(p -> p.getFileName().toString().equals(fileName))
                            .findFirst().orElseThrow(), StandardCharsets.UTF_8);
        }
    }

    /** MT940 结构样本：header 一次性 + 每行两标签 + footer 汇总与终止符，逐字节黄金。 */
    @Test
    void mt940StructureGolden(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, """
                dataset("流水") {
                    rows 2
                    field "流水号", type: "seq", width: 6
                    field "元", type: "const", value: "100"
                    field "分", type: "const", value: "56"
                    field "摘要", type: "const", value: "工资"
                    output "MT940", sink: "template", path: "MT940.txt",
                        header: ''':20:{param:批次号}
:25:{param:账号}
:28C:1/1''',
                        rows: ''':61:2611121234D{值:元:%013d},{值:分:%02d}NTRFNONREF//{值:流水号}
:86:{值:摘要}''',
                        footer: ''':62F:C261112CNY{汇总:sum:元}.00
-}'''
                }
                """, Map.of("批次号", "MT940DEMO", "账号", "6222020200123456789"));
        String content = artifactOf(batch, "MT940.txt");

        List<String> expected = List.of(
                ":20:MT940DEMO",
                ":25:6222020200123456789",
                ":28C:1/1",
                ":61:2611121234D0000000000100,56NTRFNONREF//000001",
                ":86:工资",
                ":61:2611121234D0000000000100,56NTRFNONREF//000002",
                ":86:工资",
                ":62F:C261112CNY200.00",
                "-}");
        assertEquals(expected, List.of(content.split("\n")), "MT940 应逐字节匹配黄金样例");
    }

    /** CAMT.053（XML 黄金样本）：escape=xml 只转义**数据值**，结构原样。 */
    @Test
    void camt053XmlGolden(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, """
                dataset("流水") {
                    rows 2
                    field "金额", type: "const", value: "1234.56"
                    field "摘要", type: "const", value: "A&B<C"
                    output "CAMT", sink: "template", path: "CAMT.xml", escape: "xml",
                        header: '''<?xml version="1.0" encoding="UTF-8"?>
<Document xmlns="urn:iso:std:iso:20022:tech:xsd:camt.053.001.08">
<BkToCstmStmt>
<Stmt>''',
                        rows: '<Ntry><Amt Ccy="CNY">{值:金额:%.2f}</Amt><AddtlNtryInf>{值:摘要}</AddtlNtryInf></Ntry>',
                        footer: '''<TxsNbr><Cnt>{汇总:count}</Cnt></TxsNbr>
</Stmt>
</BkToCstmStmt>
</Document>'''
                }
                """, Map.of());
        String content = artifactOf(batch, "CAMT.xml");

        String escaped = "A" + AMP + "amp;B" + AMP + "lt;C";
        List<String> expected = List.of(
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>",
                "<Document xmlns=\"urn:iso:std:iso:20022:tech:xsd:camt.053.001.08\">",
                "<BkToCstmStmt>",
                "<Stmt>",
                "<Ntry><Amt Ccy=\"CNY\">1234.56</Amt><AddtlNtryInf>" + escaped + "</AddtlNtryInf></Ntry>",
                "<Ntry><Amt Ccy=\"CNY\">1234.56</Amt><AddtlNtryInf>" + escaped + "</AddtlNtryInf></Ntry>",
                "<TxsNbr><Cnt>2</Cnt></TxsNbr>",
                "</Stmt>",
                "</BkToCstmStmt>",
                "</Document>");
        assertEquals(expected, List.of(content.split("\n")), "CAMT.053 应逐字节匹配黄金样例");
    }

    /** 缺 rows 主体是配置错误：报错点名，不产出空文件。 */
    @Test
    void missingRowsFails(@TempDir Path dir) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> runToBatch(dir, """
                dataset("流水") {
                    rows 1
                    field "单号", type: "seq", width: 4
                    output "T", sink: "template", path: "t.txt",
                        header: "只有头"
                }
                """, Map.of()));
        assertTrue(e.getMessage() != null && e.getMessage().contains("rows"), e.getMessage());
    }

    /** footer 汇总的字段必须可累加：非数字值报错并带字段名与值。 */
    @Test
    void sumNonNumericFails(@TempDir Path dir) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> runToBatch(dir, """
                dataset("流水") {
                    rows 1
                    field "摘要", type: "const", value: "不是数字"
                    output "T", sink: "template", path: "t.txt",
                        rows: "{值:摘要}",
                        footer: "{汇总:sum:摘要}"
                }
                """, Map.of()));
        assertTrue(e.getMessage() != null && e.getMessage().contains("不是数字")
                        && e.getMessage().contains("汇总字段 摘要"),
                "报错要带字段名与值：" + e.getMessage());
    }

    /** L3：正文含 {date:} 的模板——replay 复用原清单时刻，必须逐字节一致。 */
    @Test
    void templateWithDateReplays(@TempDir Path dir) throws Exception {
        Path batch = runToBatch(dir, """
                dataset("流水") {
                    rows 2
                    field "流水号", type: "seq", width: 4
                    output "T", sink: "template", path: "t.txt",
                        header: ":20:{date:yyyyMMdd}",
                        rows: ":61:{值:流水号}",
                        footer: "-}{汇总:count}"
                }
                """, Map.of());
        assertTrue(Verifier.verify(batch).ok());
        var report = new Replayer(DefaultPlugins.generators(), DefaultPlugins.sinks())
                .replay(batch, dir.resolve("replay"), dir);
        assertTrue(report.ok(), "正文含 {date:} 的模板复现应逐字节一致："
                + report.notes());
    }

    /** 文件模板（工作区相对 + {header}/{rows}/{footer} 区域标记）——MDU-7 的另一半。 */
    @Test
    void fileTemplateWithZones(@TempDir Path dir) throws Exception {
        String template = "{header}\n:20:FILEDEMO\n{/header}\n"
                + "{rows}\n:61:{值:流水号}\n{/rows}\n"
                + "{footer}\n:62F:{汇总:count}\n{/footer}\n";
        Files.writeString(dir.resolve("mt940.tpl"), template, StandardCharsets.UTF_8);
        Path batch = runToBatch(dir, """
                dataset("流水") {
                    rows 2
                    field "流水号", type: "seq", width: 4
                    output "T", sink: "template", path: "t.txt",
                        template: "mt940.tpl"
                }
                """, Map.of());
        String content = artifactOf(batch, "t.txt");
        assertEquals(List.of(":20:FILEDEMO", ":61:0001", ":61:0002", ":62F:2"),
                List.of(content.split("\n")), "文件模板应按区域标记切分并渲染");
    }
}
