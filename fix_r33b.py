# -*- coding: utf-8 -*-
import io

# OpsPipelineHandler：追加三个容 null 的小助手（class 闭 } 之前）
ph = "hermitix-orbit/app/plugins/ops/com/bb_docs/hermitix/orbit/ops/OpsPipelineHandler.java"
with io.open(ph, encoding="utf-8") as f:
    text = f.read()

helpers = """
    /** spec 组装（LinkedHashMap 容 null——description 可空，Map.of 会炸 NPE）。 */
    private static Map<String, Object> pipelineSpec(Map<String, Object> body) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("description", OpsSupport.text(body.get("description")));
        spec.put("steps", OpsSupport.json(body.get("steps")));
        spec.put("inputs", OpsSupport.json(body.get("inputs")));
        return spec;
    }

    /** 编排资源状态：常量 Active。 */
    private static Map<String, Object> pipelineStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("phase", "Active");
        return status;
    }

    /** 通用容 null 组装：k/v 成对，v 为 null 也照收（Map.of 会炸 NPE）。 */
    private static Map<String, Object> nullSafe(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }
}"""

assert text.rstrip().endswith("}")
# 找最后一个 "}"（class 闭），替换为 helpers
idx = text.rstrip().rfind("}")
text = text[:idx] + helpers + "\n"
with io.open(ph, "w", encoding="utf-8", newline="") as f:
    f.write(text)
print("helpers added")
