package com.bb_docs.hermitix.mock.server.tcp.codec;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SWIFT MT 字段级校验（M02 后补项，《12-模拟完备性与多领域扩展方案》G3 语义层）：
 * 按消息类型（103/202/940）校验**必备字段组**与**常见格式**。
 *
 * <p>口径（诚实记录，不冒充 SWIFT 网络）：
 * <ul>
 *   <li>必备字段（MF）= 挡板侧联调可用性判据，取各报文型的**核心字段集**；
 *       网络级完整校验（条件必备/CBPR+ 规则）不在挡板定位内</li>
 *   <li>「a 系列」（如 50a）= 字段**组**：50A/50F/50K 任一存在即满足（组内精确 TAG 匹配）</li>
 *   <li>格式校验只覆盖**高频字段**（32A 金额日期、23B/71A 枚举、20/21 长度、28C 序号）——
 *       其余字段透传不校验</li>
 *   <li>未收录的消息类型（非 103/202/940/950/101/300）**不校验**（透传）</li>
 * </ul>
 *
 * <p>由 {@link SwiftMtCodec} 在 decode 后调用（{@code config.validate: off} 可关）；
 * 违例返回**字段级**错误信息（decode 据此明确失败，T-6 语义）。
 */
public final class SwiftMtValidator {

    /** 必备字段组：组内任一 TAG 存在即满足；组的 key 供报错展示（如 "50a"）。 */
    public record MtSpec(List<Map.Entry<String, List<String>>> mandatoryGroups, Map<String, String> formats) {
    }

    /** 各消息型规格（103/202/940/950/101/300 核心集）。 */
    private static final Map<String, MtSpec> SPECS = buildSpecs();

    public static MtSpec specOf(String messageType) {
        return SPECS.get(messageType);
    }

    public static boolean supports(String messageType) {
        return SPECS.containsKey(messageType);
    }

    /**
     * 校验字段集：返回违例列表（每条「字段: 原因」）；空 = 通过。
     *
     * @param messageType 从 {2:} 提取的消息类型（103/202/940...）
     * @param fields      text 块字段（TAG -> 内容，多行已以 \n 连接）
     */
    public static List<String> validate(String messageType, Map<String, String> fields) {
        MtSpec spec = SPECS.get(messageType);
        List<String> violations = new ArrayList<>();
        if (spec == null) {
            return violations;   // 未收录类型：透传不校验
        }
        for (Map.Entry<String, List<String>> group : spec.mandatoryGroups()) {
            if (!hasAny(fields, group.getValue())) {
                violations.add(group.getKey() + ": 必备字段缺失（" + group.getValue() + " 任一）");
            }
        }
        for (Map.Entry<String, String> f : spec.formats().entrySet()) {
            String tag = f.getKey();
            String value = fields.get(tag);
            if (value == null) {
                continue;   // 缺失由必备组管（可选字段不做格式校验）
            }
            if (!value.matches(f.getValue())) {
                violations.add(tag + ": 格式不符（期望 " + f.getValue() + "）: " + abbreviate(value));
            }
        }
        return violations;
    }

    /** 字段组是否满足：组内任一 TAG 存在于字段集（精确匹配——parseText 已按原 TAG 入表）。 */
    private static boolean hasAny(Map<String, String> fields, List<String> tags) {
        for (String tag : tags) {
            if (fields.containsKey(tag)) {
                return true;
            }
        }
        return false;
    }

    private static String abbreviate(String v) {
        String s = v.replace("\n", "\\n");
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    /** MT103/202/940/950/101/300 核心规格（必备组 + 高频格式）。 */
    private static Map<String, MtSpec> buildSpecs() {
        Map<String, MtSpec> specs = new LinkedHashMap<>();

        // ---- MT103 客户汇款 ----
        // 必备：20 / 23B / 32A / 50a / 59a / 71A
        Map<String, String> f103 = new LinkedHashMap<>();
        f103.put("20", "\\S{1,16}");                 // 发端参考：≤16 字符
        f103.put("23B", "CRED|SPAY|SPRI|STDG");      // 服务类型码（枚举）
        f103.put("32A", "\\d{6}[A-Z]{3}[\\d,]{1,15}"); // 日期(YYMMDD)+货币(3)+金额(逗号小数)
        f103.put("71A", "OUR|SHA|BEN");              // 费用承担
        specs.put("103", new MtSpec(List.of(
            group("20", "20"),
            group("23B", "23B"),
            group("32A", "32A"),
            group("50a", "50A", "50F", "50K"),
            group("59a", "59A", "59F", "59"),
            group("71A", "71A")), f103));

        // ---- MT202 金融机构间转账 ----
        // 必备：20 / 21 / 32A / 58a
        Map<String, String> f202 = new LinkedHashMap<>();
        f202.put("20", "\\S{1,16}");
        f202.put("21", "\\S{1,16}");                 // 相关参考
        f202.put("32A", "\\d{6}[A-Z]{3}[\\d,]{1,15}");
        specs.put("202", new MtSpec(List.of(
            group("20", "20"),
            group("21", "21"),
            group("32A", "32A"),
            group("58a", "58A", "58D")), f202));

        // ---- MT940 对账单（基础集） ----
        // 必备：20 / 25 / 28C / 60a / 62a（61 多条明细不强制——联调最小集）
        Map<String, String> f940 = new LinkedHashMap<>();
        f940.put("20", "\\S{1,16}");
        f940.put("25", "\\S{1,35}");                 // 账号
        f940.put("28C", "\\d+[/\\-]?\\d*");          // 对账单序号
        specs.put("940", new MtSpec(List.of(
            group("20", "20"),
            group("25", "25"),
            group("28C", "28C"),
            group("60a", "60F", "60M"),
            group("62a", "62F", "62M")), f940));

        // ---- MT950 现金对账单（940 的轻量同构集） ----
        Map<String, String> f950 = new LinkedHashMap<>();
        f950.put("20", "\\S{1,16}");
        f950.put("25", "\\S{1,35}");
        f950.put("28C", "\\d+[/\\-]?\\d*");
        specs.put("950", new MtSpec(List.of(
            group("20", "20"),
            group("25", "25"),
            group("28C", "28C"),
            group("60a", "60F", "60M"),
            group("62a", "62F", "62M")), f950));

        // ---- MT101 汇款请求（柜面/企业网银发起汇款） ----
        // 必备：20 / 21 / 30 / 32B / 50a / 59a / 71G
        Map<String, String> f101 = new LinkedHashMap<>();
        f101.put("20", "\\S{1,16}");
        f101.put("21", "\\S{1,16}");
        f101.put("30", "\\d{6}");                    // 请求执行日期 YYMMDD
        f101.put("32B", "[A-Z]{3}[\\d,]{1,15}");    // 币种(3)+金额
        specs.put("101", new MtSpec(List.of(
            group("20", "20"),
            group("21", "21"),
            group("30", "30"),
            group("32B", "32B"),
            group("50a", "50F", "50K", "50C"),
            group("59a", "59", "59A", "59F"),
            group("71G", "71G")), f101));

        // ---- MT300 外汇确认（简化核心集） ----
        // 必备：20 / 22A / 30T / 82A / 87A / 32B
        Map<String, String> f300 = new LinkedHashMap<>();
        f300.put("20", "\\S{1,16}");
        f300.put("22A", "NEWM|AMND|CANC|CORR|DUPL|..." );   // 操作类型枚举（宽松：首词）
        f300.put("30T", "\\d{6}");                   // 成交日 YYMMDD
        f300.put("32B", "[A-Z]{3}/[A-Z]{3}[\\d,.]{1,15}");   // 货币对 + 基础货币金额（含千分位点）
        specs.put("300", new MtSpec(List.of(
            group("20", "20"),
            group("22A", "22A"),
            group("30T", "30T"),
            group("32B", "32B"),
            group("82a", "82A", "82D"),
            group("87a", "87A", "87D")), f300));

        return Map.copyOf(specs);
    }

    private static Map.Entry<String, List<String>> group(String key, String... tags) {
        return Map.entry(key, List.of(tags));
    }

    private SwiftMtValidator() {
    }
}
