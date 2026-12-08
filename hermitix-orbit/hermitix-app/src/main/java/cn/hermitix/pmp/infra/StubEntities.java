package cn.hermitix.pmp.infra;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import java.time.Instant;

/**
 * 挡板域持久化实体（QA-43 切片：Q1 模式扩展——
 * 启用开关 hermitix.persistence.stub=jpa，缺省 memory；规则集独立表原子替换）。
 */
public class StubEntities {

    @Entity
    public static class StubInstanceEntity {
        @Id
        String code;
        String name;
        String state;
        String currentRuleset;
        Instant startedAt;
        String operator;
    }

    @Entity
    public static class MatchRuleEntity {
        @Id
        String id;
        String stubCode;
        String txType;
        String matchCondition;
        String responseTemplate;
    }
}
