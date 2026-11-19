package com.bb_docs.hermitix.seed.service;

import com.bb_docs.hermitix.seed.infer.DraftScript;
import com.bb_docs.hermitix.seed.infer.JsonInferrer;
import com.bb_docs.hermitix.seed.infer.TableColumn;
import com.bb_docs.hermitix.seed.script.ScriptLoader;
import com.bb_docs.hermitix.seed.spi.model.ScriptDef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** JSON 反推（对象数组，按真实 Java 类型推断）。 */
class JsonInferTest {

    private static final String JSON = """
            [
              {"客户号":"C0001","姓名":"张三","年龄":28,"余额":1234.56,"开户日期":"2026-01-01","VIP":true},
              {"客户号":"C0002","姓名":"李四","年龄":35,"余额":99.0,"开户日期":"2026-02-15","VIP":false},
              {"客户号":"C0003","姓名":"王五","年龄":41,"余额":10000.0,"开户日期":"2026-03-20","VIP":true}
            ]
            """;

    private static Path writeJson(Path dir) throws Exception {
        Path json = dir.resolve("sample.json");
        Files.writeString(json, JSON, StandardCharsets.UTF_8);
        return json;
    }

    @Test
    void infersJsonColumns(@TempDir Path dir) throws Exception {
        JsonInferrer.Inference inference = JsonInferrer.infer(writeJson(dir));

        assertEquals(List.of("客户号", "姓名", "年龄", "余额", "开户日期", "VIP"),
                inference.columns().stream().map(TableColumn::name).toList());
        assertEquals("str", inference.columns().get(0).generator(), "客户号应为文本");
        assertEquals("int", inference.columns().get(2).generator(), "年龄应为整数");
        assertEquals("decimal", inference.columns().get(3).generator(), "余额应为小数");
        assertEquals("date", inference.columns().get(4).generator(), "开户日期应为日期");
        assertEquals("enum", inference.columns().get(5).generator(), "布尔应建议 enum(true/false)");
    }

    @Test
    void jsonDraftIsLoadable(@TempDir Path dir) throws Exception {
        Path draft = dir.resolve("draft.groovy");
        Files.writeString(draft, DraftScript.json(JsonInferrer.infer(writeJson(dir)).columns()),
                StandardCharsets.UTF_8);

        ScriptDef def = new ScriptLoader().load(draft);
        assertEquals(6, def.entities().get(0).fields().size(), "草稿应可加载");
    }
}
