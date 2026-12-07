package cn.hermitix.pmp.release;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import cn.hermitix.pmp.release.StubService.MatchRule;
import cn.hermitix.pmp.release.StubService.RejectedException;
import cn.hermitix.pmp.release.StubService.RejectedException.Reason;
import cn.hermitix.pmp.release.StubService.Repository;
import cn.hermitix.pmp.release.StubService.StubInstance;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StubServiceTest {
    private final InMemoryRepository repository = new InMemoryRepository();
    private StubService service;

    private static final class InMemoryRepository implements Repository {
        private final Map<String, StubInstance> stubs = new LinkedHashMap<>();
        private final Map<String, List<MatchRule>> rules = new LinkedHashMap<>();

        @Override
        public Optional<StubInstance> findStub(String code) {
            return Optional.ofNullable(stubs.get(code));
        }

        @Override
        public void putStub(StubInstance instance) {
            stubs.put(instance.code(), instance);
        }

        @Override
        public List<MatchRule> rules(String stubCode) {
            return List.copyOf(rules.getOrDefault(stubCode, List.of()));
        }

        @Override
        public void replaceRules(String stubCode, List<MatchRule> newRules) {
            rules.put(stubCode, List.copyOf(newRules));
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        service = new StubService(repository, Instant.parse("2026-12-07T10:00:00Z"));
        service.register("STUB-1", "支付挡板", "zhangqm");
    }

    @Test
    @DisplayName("反例：重复启动拒绝（ALREADY_RUNNING）")
    void doubleStartRejected() throws Exception {
        service.start("STUB-1", "zhangqm");
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.start("STUB-1", "lisi"));
        assertEquals(Reason.ALREADY_RUNNING, failure.reason());
    }

    @Test
    @DisplayName("正例：离线登记→启动→停止（运行态流转）")
    void stateFlow() throws Exception {
        assertEquals("OFFLINE", repository.findStub("STUB-1").orElseThrow().state());
        assertEquals("RUNNING", service.start("STUB-1", "zhangqm").state());
        assertEquals("STOPPED", service.stop("STUB-1", "zhangqm").state());
        // 停止后可再启动
        assertEquals("RUNNING", service.start("STUB-1", "zhangqm").state());
    }

    @Test
    @DisplayName("反例：规则不合格整批拒不落（加载失败保留原配置——禁半加载）")
    void hotLoadKeepsOriginal() throws Exception {
        List<MatchRule> good = List.of(new MatchRule("R-1", "PAY", "amount>0", "{\"ok\":true}"));
        assertEquals(1, service.hotLoad("STUB-1", good));
        // 混入不合格规则（响应模板空）→整批拒
        List<MatchRule> bad = List.of(
                new MatchRule("R-2", "REFUND", "amount>0", "{\"ok\":true}"),
                new MatchRule("R-3", "QUERY", "", ""));
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.hotLoad("STUB-1", bad));
        assertEquals(Reason.LOAD_FAILED, failure.reason());
        // 原配置保留
        assertEquals(1, service.rules("STUB-1").size());
        assertEquals("R-1", service.rules("STUB-1").get(0).id());
    }

    @Test
    @DisplayName("正例：规则预验证（问题清单非空断言）")
    void validateProblems() {
        List<String> problems = service.validateRules(List.of(
                new MatchRule("R-X", "", "", "{\"ok\":true}")));
        assertEquals(2, problems.size());  // 交易类型空＋响应模板空
        assertTrue(problems.get(0).contains("R-X"));
    }

    @Test
    @DisplayName("反例：重复登记拒（DUPLICATE）")
    void duplicateRegisterRejected() {
        RejectedException failure = assertThrows(RejectedException.class,
                () -> service.register("STUB-1", "重复", "zhangqm"));
        assertEquals(Reason.DUPLICATE, failure.reason());
    }
}
