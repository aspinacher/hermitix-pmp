package com.bb_docs.hermitix.orbit.mock;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipOutputStream;

/**
 * OpenResty 运行时的**交易打包器**（S-182 P1，40 册 §四）——「按 runtime_code 分发」的 openresty 分支。
 * zip 结构（package_kind=archive）：
 *
 * <pre>
 * &lt;实例名&gt;.zip
 * ├── conf/nginx.conf     ← mock_instance.conf_body 原样（空 ⇒ 1001 拒绝打包，明示先在 IDE 保存）
 * └── lua/&lt;交易名&gt;.lua     ← 每条启用规则的 script_body（交易名 sanitize 后落盘，重名 -2/-3 去重）
 * </pre>
 *
 * <p><b>IDE 文件就是打包真源</b>：conf 与 lua 都是文件本身（无 YAML 解析、无字段投影）——
 * nginx.conf 平台不生成（管理台不越界成配置生成器，40 册 §十五），未保存 ⇒ 拒绝并明示。
 * 响应形状（fileName/size/txnCount/content）由 MockTxnPackage 统一给，本类只产 zip。</p>
 *
 * <p><b>声明式三板斧列不消费</b>（method/path/resp_*）：一条规则 = 一个 lua 文件
 * （name → 文件名、script_body → 内容、enabled → 进不进包、order_index → 排序，40 册 §3.4）；
 * 数据保留，实例切回 disguiser 不丢任何东西。</p>
 *
 * @author aspinacher
 * @since 2026-11-18
 */
final class OpenRestyTxnPackage {

    private OpenRestyTxnPackage() {
    }

    /** 打包被**语义性拒绝**（conf 未保存 / 没有 lua 规则）——码原样透给用户，不算打包失败。 */
    static final class Reject extends RuntimeException {
        final int code;

        Reject(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    /**
     * 可打包的规则：启用（mock.rule.forPack 已滤）且 script_body 非空——
     * **空脚本规则跳过不进包**（全空 ⇒ 上层 1004，同 disguiser 无规则口径）。
     */
    static List<Map<String, Object>> packable(List<Map<String, Object>> rows) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object body = row.get("scriptBody");
            if (body != null && !String.valueOf(body).isBlank()) {
                out.add(row);
            }
        }
        return out;
    }

    /**
     * 打 zip；conf 未保存 Reject(1001)；一条 lua 都没有 Reject(1004)。
     * 复用 MockTxnPackage 的 entry/sanitize（**一处定义**：白名单与写入口不抄第二份）。
     */
    static byte[] buildZip(Map<String, Object> instance, List<Map<String, Object>> rows) throws Exception {
        Object conf = instance.get("confBody");
        if (conf == null || String.valueOf(conf).isBlank()) {
            throw new Reject(1001, "nginx.conf 未保存，先在 IDE 编辑并保存 conf 再打包");
        }
        List<Map<String, Object>> luaRows = packable(rows);
        if (luaRows.isEmpty()) {
            throw new Reject(1004, "该挡板实例下没有可打包的 lua 规则：" + instance.get("name"));
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            MockTxnPackage.entry(zip, "conf/nginx.conf", String.valueOf(conf));
            Set<String> used = new HashSet<>();
            int index = 0;
            for (Map<String, Object> row : luaRows) {
                index++;
                String base = row.get("name") == null ? null : String.valueOf(row.get("name")).trim();
                String name = MockTxnPackage.sanitize(base == null || base.isEmpty() ? "txn" + index : base);
                // **重名 -2/-3 去重**（40 册 §十四.4）：规则名本无唯一约束，打包兜底去重，IDE 不拦
                String file = name;
                int copy = 2;
                while (!used.add(file)) {
                    file = name + "-" + copy++;
                }
                MockTxnPackage.entry(zip, "lua/" + file + ".lua", String.valueOf(row.get("scriptBody")));
            }
        }
        return out.toByteArray();
    }
}
