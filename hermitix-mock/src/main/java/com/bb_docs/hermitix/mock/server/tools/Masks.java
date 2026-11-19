package com.bb_docs.hermitix.mock.server.tools;

import org.apache.commons.lang3.StringUtils;

/**
 * 脱敏工具（脚本 {@code request.tools.mask}）：卡号 / 手机号 / 身份证 / 姓名 / 邮箱。
 *
 * <p><b>为什么自实现</b>：脱敏规则是**合规口径**（保留几位、用什么字符），各机构不同，
 * 没有通用库能覆盖；这里给一套常见默认，规则集中在一处便于按机构调整。
 *
 * <p>边界：入参过短时**保守处理**（不因脱敏反而暴露全串）——见各方法注释。
 */
public final class Masks {

    private static final char MASK = '*';

    public Masks() {
    }

    /** 银行卡号：保留前 6 后 4，中间等长掩码（长度 &lt;= 10 时保留前 2 后 2）。 */
    public String card(String no) {
        String s = trim(no);
        if (s.length() <= 4) {
            return StringUtils.repeat(MASK, s.length());
        }
        int keepFront = s.length() > 10 ? 6 : 2;
        int keepBack = s.length() > 10 ? 4 : 2;
        return keepFront(s, keepFront) + StringUtils.repeat(MASK, s.length() - keepFront - keepBack)
            + keepBack(s, keepBack);
    }

    /** 手机号：保留前 3 后 4（{@code 138****1234}）。 */
    public String phone(String no) {
        return keepFrontBack(no, 3, 4);
    }

    /** 身份证：保留前 6 后 4（{@code 110101********1234}）。 */
    public String idCard(String no) {
        return keepFrontBack(no, 6, 4);
    }

    /** 姓名：保留首字，其余掩码（{@code 张**}；单字姓名原样返回）。 */
    public String name(String n) {
        String s = trim(n);
        if (s.length() <= 1) {
            return s;
        }
        return s.charAt(0) + StringUtils.repeat(MASK, s.length() - 1);
    }

    /** 邮箱：保留首字符与域名（{@code a***@example.com}）。 */
    public String email(String mail) {
        String s = trim(mail);
        int at = s.indexOf('@');
        if (at <= 0) {
            return keepFrontBack(s, 1, 2);
        }
        String local = s.substring(0, at);
        String domain = s.substring(at);
        if (local.length() <= 1) {
            return local + MASK + domain;
        }
        return local.charAt(0) + StringUtils.repeat(MASK, Math.max(1, local.length() - 1)) + domain;
    }

    /** 通用：保留前 keepFront 后 keepBack，中间等长掩码。 */
    public String generic(String text, int keepFront, int keepBack) {
        return keepFrontBack(text, keepFront, keepBack);
    }

    private static String keepFrontBack(String text, int front, int back) {
        String s = trim(text);
        if (s.length() <= front + back) {
            // 太短：无法"保留两端"而不全露 —— 只保留首位，其余掩码（保守）
            if (s.length() <= 1) {
                return StringUtils.repeat(MASK, s.length());
            }
            return s.charAt(0) + StringUtils.repeat(MASK, s.length() - 1);
        }
        return keepFront(s, front) + StringUtils.repeat(MASK, s.length() - front - back) + keepBack(s, back);
    }

    private static String keepFront(String s, int n) {
        return n <= 0 ? "" : s.substring(0, Math.min(n, s.length()));
    }

    private static String keepBack(String s, int n) {
        return n <= 0 ? "" : s.substring(Math.max(0, s.length() - n));
    }

    private static String trim(String s) {
        return s == null ? "" : s.trim();
    }
}
