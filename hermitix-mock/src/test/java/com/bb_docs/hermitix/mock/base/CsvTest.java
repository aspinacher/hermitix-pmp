package com.bb_docs.hermitix.mock.server.base;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * CSV 读写（RFC 4180 口径）：引号 / 换行 / 中文 BOM 三个坑的钉子。
 *
 * <p>为什么值得单独测：服务器清单的「导出→改→导入」闭环全靠它——把带逗号的名称、
 * 带引号的口令路径、或多行文本写坏，用户拿到表格改完再导入就会**静默丢字段**。
 */
class CsvTest {

    @Test
    @DisplayName("写：仅在必要时加引号，内部引号双写")
    void write_quotesOnlyWhenNeeded() {
        assertEquals("a,b,c", Csv.line(List.of("a", "b", "c")), "普通值不加引号");
        assertEquals("\"a,b\",c", Csv.line(List.of("a,b", "c")), "含逗号要加引号");
        assertEquals("\"他说\"\"你好\"\"\",x", Csv.line(List.of("他说\"你好\"", "x")), "内部引号双写");
        assertEquals("\"line1\nline2\"", Csv.line(List.of("line1\nline2")), "含换行要加引号");
        assertEquals("", Csv.line(java.util.Collections.singletonList(null)), "null 视作空串");
    }

    @Test
    @DisplayName("写：整体带 UTF-8 BOM（Excel 打开中文才不乱码）")
    void write_hasBom() {
        String csv = Csv.write(List.of("名称"), List.of(List.of("挡板测试机")));
        assertTrue(csv.startsWith(Csv.BOM), "应以 BOM 开头");
        assertTrue(csv.contains("挡板测试机"), "中文原样写入");
        assertTrue(csv.contains("\r\n"), "行尾用 CRLF");
    }

    @Test
    @DisplayName("读：往返一致（BOM / 引号 / 逗号 / 换行 / CRLF 都能还原）")
    void read_roundTrip() {
        List<String> headers = List.of("key", "name", "desc");
        List<List<String>> rows = List.of(
            List.of("m-1", "带,逗号", "第一行\n第二行"),
            List.of("m-2", "含\"引号\"", ""),
            List.of("m-3", "普通", "值"));
        String csv = Csv.write(headers, rows);

        List<Map<String, String>> back = Csv.read(csv);
        assertEquals(3, back.size(), "行数应一致（BOM 与 CRLF 不应产生空行）");
        assertEquals("带,逗号", back.get(0).get("name"));
        assertEquals("第一行\n第二行", back.get(0).get("desc"), "字段内换行应还原");
        assertEquals("含\"引号\"", back.get(1).get("name"));
        assertEquals("", back.get(1).get("desc"));
        assertEquals("m-3", back.get(2).get("key"));
    }

    @Test
    @DisplayName("读：容忍无 BOM / LF 行尾 / 末尾空行 / 缺列 / 空表头列被跳过")
    void read_lenient() {
        String csv = "key,name\nm-1,甲\n\nm-2\n";     // 无 BOM、LF、含空行、m-2 缺 name
        List<Map<String, String>> rows = Csv.read(csv);
        assertEquals(2, rows.size(), "空行应被跳过");
        assertEquals("甲", rows.get(0).get("name"));
        assertEquals("", rows.get(1).getOrDefault("name", ""), "缺列按空串");

        // 空表头列（如 Excel 导出的多余列）不参与映射
        List<Map<String, String>> withBlankHeader = Csv.read("key,,name\nm-1,x,甲\n");
        assertEquals(1, withBlankHeader.size());
        assertFalse(withBlankHeader.get(0).containsKey(""), "空表头列应被跳过");
        assertEquals("甲", withBlankHeader.get(0).get("name"));
    }

    @Test
    @DisplayName("读：未闭合引号容忍不崩（不抛异常）")
    void read_unclosedQuoteTolerated() {
        // 引号内未闭合：解析器应容忍（把其后内容并入该字段），不抛异常
        List<Map<String, String>> rows = Csv.read("key,name\nm-1,\"未闭合\nm-2,x\n");
        assertNotNull(rows, "未闭合引号不应导致崩溃");
    }

    @Test
    @DisplayName("读：空字符串/只有表头 ⇒ 空结果")
    void read_emptyAndHeaderOnly() {
        assertTrue(Csv.read("").isEmpty());
        assertTrue(Csv.read("key,name\n").isEmpty(), "只有表头应无数据行");
    }

    @Test
    @DisplayName("读：逗号后的引号字段（含逗号）、空字段、空引号字段")
    void read_moreEdges() {
        List<Map<String, String>> r = Csv.read("a,b,c\n1,,3\n\"x,y\",\"\",z\n");
        assertEquals(2, r.size());
        assertEquals("", r.get(0).get("b"), "空的非引号字段应为空串");
        assertEquals("x,y", r.get(1).get("a"), "逗号后的引号字段含逗号应还原");
        assertEquals("", r.get(1).get("b"), "空引号字段应为空串");
        assertEquals("z", r.get(1).get("c"));
    }

    @Test
    @DisplayName("读：多列全空行被跳过（不产出空记录）")
    void read_multiColumnBlankRowSkipped() {
        List<Map<String, String>> r = Csv.read("a,b\n,\n1,2\n");
        assertEquals(1, r.size(), "全空行应被跳过: " + r);
        assertEquals("1", r.get(0).get("a"));
        assertEquals("2", r.get(0).get("b"));
    }

    @Test
    @DisplayName("读：null 输入 ⇒ 空结果")
    void read_null() {
        assertTrue(Csv.read(null).isEmpty());
    }

    @Test
    @DisplayName("写：含换行/CR 的值加引号")
    void write_quotesNewlineAndCr() {
        assertEquals("\"a\nb\",\"c\rd\"", Csv.line(List.of("a\nb", "c\rd")),
            "含换行或 CR 的值应被引号包裹");
    }
}
