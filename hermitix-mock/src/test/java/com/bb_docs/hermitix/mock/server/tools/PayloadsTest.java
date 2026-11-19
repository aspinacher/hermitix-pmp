package com.bb_docs.hermitix.mock.server.tools;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Payloads 报文格式转换的行为守卫：JSON↔XML、定长（含按域填充）、分隔符、KV。
 * 全部纯函数、离线可测——挡板「入站拆字段、出站按契约组装」的核心。
 */
class PayloadsTest {

    private final Payloads p = new Payloads();

    @Test
    @DisplayName("JSON↔XML 往返；根元素固定 request")
    void jsonXmlRoundTrip() {
        String xml = p.jsonToXml("{\"acct\":\"6222\",\"amt\":100}");
        assertTrue(xml.startsWith("<request>"), "XML 必须单根: " + xml);
        assertTrue(xml.contains("<acct>6222</acct>"), xml);
        String back = p.xmlToJson(xml);
        assertTrue(back.contains("\"acct\""), back);
        assertTrue(back.contains("6222"), back);
    }

    @Test
    @DisplayName("坏 JSON/坏 XML → 明确报错")
    void malformedRejected() {
        assertThrows(IllegalArgumentException.class, () -> p.jsonToXml("{broken"));
        assertThrows(IllegalArgumentException.class, () -> p.xmlToJson("<broken"));
        assertThrows(IllegalArgumentException.class, () -> p.jsonPretty("{broken"));
        assertThrows(IllegalArgumentException.class, () -> p.jsonGet("{broken", "/a"));
    }

    @Test
    @DisplayName("jsonPretty 缩进与 jsonGet 指针取值（缺→null）")
    void prettyAndGet() {
        String pretty = p.jsonPretty("{\"a\":1}");
        assertTrue(pretty.contains("\n"), "应有换行缩进");
        assertEquals("6222", p.jsonGet("{\"data\":{\"acct\":\"6222\"}}", "/data/acct"));
        assertNull(p.jsonGet("{\"a\":1}", "/nope"), "缺指针应 null");
    }

    @Test
    @DisplayName("定长拆分：去尾部空格、不足补空、多余忽略")
    void fixedToJson() {
        String j = p.fixedToJson("6222      ZHANG SAN 100", "acct:10;name:10;amt:3");
        assertTrue(j.contains("\"acct\":\"6222\""), j);
        assertTrue(j.contains("\"name\":\"ZHANG SAN\""), j);
        assertTrue(j.contains("\"amt\":\"100\""), j);
        // 不足：后续字段空串
        String short_ = p.fixedToJson("AB", "a:5;b:5");
        assertTrue(short_.contains("\"a\":\"AB\""), short_);
        assertTrue(short_.contains("\"b\":\"\""), short_);
    }

    @Test
    @DisplayName("定长组装：右补空格、超宽截断、指定填充字符")
    void jsonToFixed() {
        assertEquals("AB   ", p.jsonToFixed("{\"a\":\"AB\"}", "a:5"));
        assertEquals("ABC", p.jsonToFixed("{\"a\":\"ABCDEFG\"}", "a:3"), "超宽截断");
        assertEquals("000AB", p.jsonToFixedPadded("{\"a\":\"AB\"}", "a:5", "0", false), "padRight=false=左补零");
    }

    @Test
    @DisplayName("按域填充：0 隐含左补、显式 L/R、非法方向与规格报错")
    void jsonToFixedByField() {
        assertEquals("00006222ZHANG   ",
            p.jsonToFixedByField("{\"acct\":\"6222\",\"name\":\"ZHANG\"}", "acct:8:0;name:8"),
            "数字域左补零 + 文本域右补空格");
        assertEquals("000006222",
            p.jsonToFixedByField("{\"acct\":\"6222\"}", "acct:9:0L"), "显式 L=左补 0");
        assertEquals("622200000",
            p.jsonToFixedByField("{\"acct\":\"6222\"}", "acct:9:0R"), "显式 R=右补 0");
        assertThrows(IllegalArgumentException.class,
            () -> p.jsonToFixedByField("{}", "acct:8:0:X"), "第 4 段方向非 L/R 应报错");
        assertThrows(IllegalArgumentException.class,
            () -> p.jsonToFixedByField("{}", "acct"), "缺宽度应报错");
        assertThrows(IllegalArgumentException.class,
            () -> p.jsonToFixedByField("{}", "acct:0"), "宽度非正应报错");
        assertThrows(IllegalArgumentException.class,
            () -> p.jsonToFixedByField("{}", "acct:abc"), "宽度非整数应报错");
    }

    @Test
    @DisplayName("分隔符拆分/组装往返（空项保留）")
    void delimRoundTrip() {
        String j = p.delimToJson("6222|ZHANG|100", "|", "acct,name,amt");
        assertTrue(j.contains("\"name\":\"ZHANG\""), j);
        String back = p.jsonToDelim(j, "|", "acct,name,amt");
        assertEquals("6222|ZHANG|100", back);
        // 字段多于值：补空串
        String more = p.delimToJson("A|B", "|", "x,y,z");
        assertTrue(more.contains("\"z\":\"\""), more);
    }

    @Test
    @DisplayName("KV 拆分/组装往返；无分隔符记录按空值键")
    void kvRoundTrip() {
        String j = p.kvToJson("k1=v1|k2=v2", "|", "=");
        assertTrue(j.contains("\"k1\":\"v1\""), j);
        assertEquals("k1=v1|k2=v2", p.jsonToKv(j, "|", "="));
        String bare = p.kvToJson("flag|k=v", "|", "=");
        assertTrue(bare.contains("\"flag\":\"\""), bare);
    }

    @Test
    @DisplayName("toMap：非对象 JSON 明确报错")
    void toMapRejectsNonObject() {
        assertThrows(IllegalArgumentException.class, () -> p.toMap("[1,2]"));
        assertThrows(IllegalArgumentException.class, () -> p.toMap("not-json"));
    }
}