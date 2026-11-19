package com.bb_docs.hermitix.mock.server.tcp;

import com.bb_docs.hermitix.mock.server.tcp.context.TcpRequestContext;
import com.bb_docs.hermitix.mock.server.tcp.context.TcpResponseContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * TCP **声明式字段级响应**（M09，《12-模拟完备性与多领域扩展方案》）：
 * `transaction.yaml` 的 {@code response:} 节——「响应 = 请求域的简单函数」的 8583 交易
 * **不写脚本**，按域声明应答：
 *
 * <pre>{@code
 * # codec.type: iso8583 时有效（fields 域表见 M06）
 * response:
 *   msgType: "0110"
 *   tpdu: "0001"
 *   field39: "00"            # 字面量
 *   field37: "${field37}"    # 占位引用请求头（echo 请求域）
 *   field38: "AUTH${field11}"# 字面量与占位可混排
 * }</pre>
 *
 * <p>占位语法：{@code ${<请求头名>}}——取请求 headers（iso8583 解出的 fieldN/msgType/tpdu 等），
 * **取不到替换为空串**（文档化；不做嵌套表达式——那是脚本的事，本节只覆盖「简单函数」）。
 * 渲染结果即响应 headers，交由 iso8583 编码器重建位图与域数据（与脚本写 fieldN 同一条编码路径）。
 */
public final class TcpFixedResponse {

    private static final Logger log = LoggerFactory.getLogger(TcpFixedResponse.class);

    /** 头名 -> 模板值（保持声明顺序，输出确定性）。 */
    private final Map<String, String> templates;

    private TcpFixedResponse(Map<String, String> templates) {
        this.templates = Map.copyOf(templates);
    }

    /** 从 {@code response:} 映射解析；值统一转字符串（yaml 数字等）。 */
    public static TcpFixedResponse fromConfig(Map<String, Object> cfg, String txName) {
        Map<String, String> t = new LinkedHashMap<>();
        for (Map.Entry<?, ?> e : cfg.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) {
                log.warn("response: 存在空键/空值，跳过（交易: {}）", txName);
                continue;
            }
            t.put(e.getKey().toString(), e.getValue().toString());
        }
        if (t.isEmpty()) {
            return null;
        }
        return new TcpFixedResponse(t);
    }

    /**
     * 请求时渲染：逐键替换 {@code ${name}} 占位（取请求头；取不到置空串），得到响应上下文。
     */
    public TcpResponseContext render(TcpRequestContext req) {
        TcpResponseContext resp = new TcpResponseContext();
        templates.forEach((name, tpl) -> resp.setHeader(name, renderTemplate(tpl, req)));
        return resp;
    }

    /** 声明的响应头数（日志/观测用）。 */
    public int headerCount() {
        return templates.size();
    }

    /** 替换 {@code ${name}}：请求头存在取其值，否则空串。 */
    private static String renderTemplate(String tpl, TcpRequestContext req) {
        StringBuilder out = new StringBuilder(tpl.length());
        int i = 0;
        while (true) {
            int start = tpl.indexOf("${", i);
            if (start < 0) {
                out.append(tpl, i, tpl.length());
                return out.toString();
            }
            int end = tpl.indexOf('}', start + 2);
            if (end < 0) {
                out.append(tpl, i, tpl.length());   // 未闭合：按字面处理（文档化）
                return out.toString();
            }
            out.append(tpl, i, start);
            String name = tpl.substring(start + 2, end).trim();
            String v = name.isEmpty() ? "" : req.getHeader(name);
            out.append(v != null ? v : "");
            i = end + 1;
        }
    }
}
