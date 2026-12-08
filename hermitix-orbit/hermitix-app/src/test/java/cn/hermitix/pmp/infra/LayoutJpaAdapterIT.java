package cn.hermitix.pmp.infra;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.access.LayoutService;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * QA-41：布局域 jpa 模式 H2 往返（复合键 upsert/删除 round-trip）。
 */
@SpringBootTest(properties = "hermitix.persistence.layout=jpa")
class LayoutJpaAdapterIT {

    @Autowired
    private LayoutJpaAdapter adapter;

    @Test
    @DisplayName("jpa 模式：布局域 H2 往返（复合键 upsert/删除 round-trip）")
    void layoutRoundTrip() {
        // 首存
        adapter.put(new LayoutService.Layout("zhangqm", "desktop",
                "{\"widgets\":[]}", Instant.parse("2026-12-07T10:00:00Z")));
        assertEquals("{\"widgets\":[]}",
                adapter.find("zhangqm", "desktop").orElseThrow().layoutJson());
        // 复合键 upsert（同键覆盖）
        adapter.put(new LayoutService.Layout("zhangqm", "desktop",
                "{\"widgets\":[\"chart\"]}", Instant.parse("2026-12-07T11:00:00Z")));
        assertEquals("{\"widgets\":[\"chart\"]}",
                adapter.find("zhangqm", "desktop").orElseThrow().layoutJson());
        // 删除
        adapter.delete("zhangqm", "desktop");
        assertTrue(adapter.find("zhangqm", "desktop").isEmpty());
    }
}
