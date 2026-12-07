package cn.hermitix.pmp.access;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.access.LayoutService.Layout;
import cn.hermitix.pmp.access.LayoutService.RejectedException;
import cn.hermitix.pmp.access.LayoutService.Repository;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LayoutServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private LayoutService service;

    private static final String VALID = "{\"version\":\"v1\",\"panels\":[{\"id\":\"home\",\"x\":2,\"y\":1,\"w\":4,\"h\":3}]}";
    private static final String BROKEN = "{version broken";
    private static final String OLD_VERSION = "{\"version\":\"v0\",\"panels\":[]}";

    private static final class InMemoryRepository implements Repository {
        private final Map<String, Layout> data = new HashMap<>();

        private String key(String user, String breakpoint) {
            return user + "/" + breakpoint;
        }

        @Override
        public Optional<Layout> find(String user, String breakpoint) {
            return Optional.ofNullable(data.get(key(user, breakpoint)));
        }

        @Override
        public void put(Layout layout) {
            data.put(key(layout.user(), layout.breakpoint()), layout);
        }

        @Override
        public void delete(String user, String breakpoint) {
            data.remove(key(user, breakpoint));
        }
    }

    @BeforeEach
    void setUp() {
        service = new LayoutService(repository, Instant.parse("2026-12-07T10:00:00Z"));
    }

    @Test
    @DisplayName("正例：保存→恢复一致（拖拽落位与保存结果一致）")
    void saveRestore() throws Exception {
        service.save("zhangqm", "desktop", VALID);
        assertEquals(VALID, service.load("zhangqm", "desktop"));
    }

    @Test
    @DisplayName("正例：断点独立（desktop/mobile 互不覆盖不丢已存）")
    void breakpointsIndependent() throws Exception {
        service.save("zhangqm", "desktop", VALID);
        String mobile = "{\"version\":\"v1\",\"panels\":[{\"id\":\"home\",\"x\":0,\"y\":0,\"w\":12,\"h\":2}]}";
        service.save("zhangqm", "mobile", mobile);
        assertEquals(VALID, service.load("zhangqm", "desktop"));  // desktop 不被覆盖
        assertEquals(mobile, service.load("zhangqm", "mobile"));
    }

    @Test
    @DisplayName("反例：损坏数据回落默认（禁抛错白屏）；版本不符回落默认")
    void corruptFallsBack() throws Exception {
        service.save("zhangqm", "desktop", BROKEN);
        assertEquals(LayoutService.DEFAULT_LAYOUT, service.load("zhangqm", "desktop"));
        service.save("zhangqm", "desktop", OLD_VERSION);
        assertEquals(LayoutService.DEFAULT_LAYOUT, service.load("zhangqm", "desktop"));
    }

    @Test
    @DisplayName("正例：重置默认（删保存后 load 回默认）；未保存也回默认")
    void resetToDefault() throws Exception {
        assertTrue(service.load("lisi", "desktop").contains("\"version\":\"v1\""));  // 未保存回默认
        service.save("zhangqm", "desktop", VALID);
        service.reset("zhangqm", "desktop");
        assertEquals(LayoutService.DEFAULT_LAYOUT, service.load("zhangqm", "desktop"));
    }

    @Test
    @DisplayName("反例：空布局拒存（MISSING_LAYOUT）")
    void emptyLayoutRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.save("zhangqm", "desktop", "  "));
        assertEquals(RejectedException.Reason.MISSING_LAYOUT, failure.reason());
    }
}
