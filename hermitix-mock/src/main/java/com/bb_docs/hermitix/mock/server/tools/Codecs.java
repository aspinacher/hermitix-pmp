package com.bb_docs.hermitix.mock.server.tools;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * 编解码工具（脚本 {@code request.tools.encode}）：base64 / hex / URL。
 *
 * <p><b>为什么用 JDK 而不引 commons-codec</b>：{@code java.util.Base64} 与
 * {@code URLEncoder} 是 JDK 标准实现，功能完全覆盖挡板场景；再引一个库只增加体积，
 * 不增加能力（用户 2026-11-15「用成熟包」的本意是**不自己造轮子**，JDK 标准库即成熟实现）。
 */
public final class Codecs {

    public Codecs() {
    }

    // ===== Base64 =====

    /** 文本（UTF-8）→ Base64 字符串。 */
    public String base64(String text) {
        return text == null ? "" : Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
    }

    /** 字节 → Base64 字符串（二进制安全）。 */
    public String base64Bytes(byte[] data) {
        return data == null ? "" : Base64.getEncoder().encodeToString(data);
    }

    /** Base64 → 文本（UTF-8）；非法输入抛 {@link IllegalArgumentException}（不静默返回空）。 */
    public String base64Decode(String b64) {
        return new String(base64DecodeBytes(b64), StandardCharsets.UTF_8);
    }

    /** Base64 → 字节（二进制安全）。 */
    public byte[] base64DecodeBytes(String b64) {
        return Base64.getDecoder().decode(trim(b64));
    }

    /** URL 安全 Base64（{@code -_} 变体，无填充）——用于放进 URL/文件名的场景。 */
    public String base64Url(String text) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            (text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
    }

    // ===== Hex =====

    /** 字节 → 小写十六进制。 */
    public String hex(byte[] data) {
        if (data == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /** 十六进制字符串 → 字节；非十六进制/奇数长度抛异常。 */
    public byte[] unhex(String hex) {
        String s = trim(hex);
        if ((s.length() & 1) != 0) {
            throw new IllegalArgumentException("十六进制串长度必须为偶数: " + s.length());
        }
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            int hi = Character.digit(s.charAt(i * 2), 16);
            int lo = Character.digit(s.charAt(i * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                throw new IllegalArgumentException("非法十六进制字符，位置 " + (i * 2) + ": " + s);
            }
            out[i] = (byte) ((hi << 4) | lo);
        }
        return out;
    }

    /** 文本（UTF-8）→ 十六进制。 */
    public String hexText(String text) {
        return hex((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
    }

    // ===== URL =====

    /** URL 编码（UTF-8，application/x-www-form-urlencoded 规则）。 */
    public String urlEncode(String text) {
        return java.net.URLEncoder.encode(text == null ? "" : text, StandardCharsets.UTF_8);
    }

    /** URL 解码；非法转义抛 {@link IllegalArgumentException}。 */
    public String urlDecode(String text) {
        return java.net.URLDecoder.decode(text == null ? "" : text, StandardCharsets.UTF_8);
    }

    /** 把任意对象按 UTF-8 转文本（null → 空串）；给其它工具的入参归一用。 */
    static String str(Object v) {
        return v == null ? "" : String.valueOf(v);
    }

    /** 去空白（含首尾与中间所有空白）——Base64/Hex 常被换行折行，容忍之。 */
    static String trim(String s) {
        return s == null ? "" : s.replaceAll("\\s+", "");
    }
}
