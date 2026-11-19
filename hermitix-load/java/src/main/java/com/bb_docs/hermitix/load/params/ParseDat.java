package com.bb_docs.hermitix.load.params;

import java.util.ArrayList;
import java.util.List;

/**
 * .dat 参数文件解析：一行一值。与 Go 版内部规则对应。
 *
 * <p># 开头是注释行;整行空白跳过;去掉行尾空白——
 * 数据文件常从表格里粘出来,行尾多一个空格会让参数值带上空格,
 * 而服务端对 "13800000001 " 是当另一个值处理的。
 */
public final class ParseDat {

    private ParseDat() {
    }

    public static List<String> parse(String content) {
        List<String> out = new ArrayList<>();
        for (String line : content.split("\n", -1)) {
            String t = line.strip();
            if (t.isEmpty() || t.startsWith("#")) {
                continue;
            }
            out.add(t);
        }
        return out;
    }
}