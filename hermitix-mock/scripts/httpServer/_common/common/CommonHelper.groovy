// 全局公共工具：参数校验 / ID 生成 / JSON 序列化（_common.zip 共享，所有交易组可直接 import）
package common

class CommonHelper {

    /** 断言 map 中给定键均非空白；缺一个即抛 IllegalArgumentException（挡板回错误响应）。 */
    static void requireNonBlank(Map json, String... keys) {
        for (String k in keys) {
            def v = json?.get(k)
            if (v == null || String.valueOf(v).isBlank()) {
                throw new IllegalArgumentException("缺少必填参数: " + k)
            }
        }
    }

    /** 生成形如 <前缀>_<时间戳>_<4位随机> 的演示 ID。 */
    static String genId(String prefix) {
        return prefix + "_" + System.currentTimeMillis() + "_" +
            UUID.randomUUID().toString().substring(0, 4)
    }

    /** 序列化为 JSON 字符串。 */
    static String toJson(Object obj) {
        return new groovy.json.JsonBuilder(obj).toString()
    }
}
