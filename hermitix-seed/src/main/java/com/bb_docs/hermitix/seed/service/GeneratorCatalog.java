package com.bb_docs.hermitix.seed.service;

import java.util.List;
import java.util.Map;

/**
 * 内置字段生成器的中文标签与说明（见 docs/17 §5）。
 *
 * <p>供 GUI/Web 的「字段类型」下拉与提示使用——三端共用同一份，避免各写一套。
 * 第三方插件的生成器不在这里，其标签由插件自身的 `params()` 自描述提供。
 */
public final class GeneratorCatalog {

    private static final Map<String, String[]> INFO = Map.ofEntries(
            Map.entry("seq", new String[]{"序号", "定宽流水号，可配前缀/宽度/起始/步长"}),
            Map.entry("const", new String[]{"常量", "每行都是同一个固定值，可配取值"}),
            Map.entry("enum", new String[]{"枚举", "从取值集合中确定性挑选，可配取值"}),
            Map.entry("dict", new String[]{"字典", "按行号从字典取值，可精确控制各值占比"}),
            Map.entry("int", new String[]{"整数", "区间内确定性随机整数，可配上下限"}),
            Map.entry("decimal", new String[]{"小数", "区间内小数，可配小数位"}),
            Map.entry("date", new String[]{"日期", "区间内日期，可配格式"}),
            Map.entry("str", new String[]{"随机字符串", "字母数字串，可配长度范围"}),
            Map.entry("ref", new String[]{"关联引用", "按行号映射引用其它实体的字段，可配映射"}),
            Map.entry("idcard", new String[]{"身份证号", "18 位，含 GB 11643 校验位，可配地区/性别/生日起止"}),
            Map.entry("phone", new String[]{"手机号", "11 位，可配号段前缀"}),
            Map.entry("email", new String[]{"邮箱", "随机本地部分，可配域名"}),
            Map.entry("name", new String[]{"中文姓名", "常见姓 + 1~2 个名字用字，可配生僻字/少数民族形态"}),
            Map.entry("address", new String[]{"中文地址", "省市成对取值 + 路号"}),
            Map.entry("bankcard", new String[]{"银行卡号", "含 Luhn 校验位，可配卡 BIN/长度"}),
            Map.entry("uscc", new String[]{"统一社会信用代码", "含 GB 32100 校验码"}),
            Map.entry("custom", new String[]{"逃生舱", "自定义闭包按行算值（f 为取值上下文），仅本地执行"}));

    private GeneratorCatalog() {
    }

    public static String label(String type) {
        String[] info = INFO.get(type);
        return info == null ? type : info[0];
    }

    public static String description(String type) {
        String[] info = INFO.get(type);
        return info == null ? "" : info[1];
    }

    /** 已知的内置类型（按中文标签排序，便于下拉展示）。 */
    public static List<String> knownTypes() {
        return INFO.keySet().stream()
                .sorted((a, b) -> label(a).compareTo(label(b)))
                .toList();
    }
}
