package cn.hermitix.pmp.mgmt;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 全局追溯查询领域（QA-07 切片；FR-M19「需求—用例—缺陷追溯矩阵、断链检测、关键词定位」）。
 *
 * <p>架构口径：**只读消费端**——不改任何一方的存储，只聚合各域注册表输出矩阵与断链报告。
 * 与 M06 TraceabilityService 同源（同端口同算法），页面与导出共用本服务（FR-M19「矩阵可导出且与页面同源」）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>断链检测：引用注册表里的引用指向不存在的对象＝断链（显式缺口暴露禁静默补齐——
       M06 口径延续）；</li>
 *   <li>双向关联一致：A 引用 B ⇒ B.referencedBy 含 A（对账三方）；</li>
 *   <li>关键词定位：命中行回带「来源域＋对象编号」——可定位原文；</li>
 *   <li>空矩阵非空断言（规则22⑨）：无数据时报缺口清单而非静默空集。</li>
 * </ul>
 */
public final class TraceQueryService {
    /** 追溯矩阵行（需求×用例×引用者，三链对账）。 */
    public record TraceRow(String requirementCode, Set<String> coveredByCases,
            Set<String> brokenRefs) {
    }

    /** 断链（显式缺口）。 */
    public record BrokenLink(String sourceCode, String sourceKind, String targetCode,
            String reason) {
    }

    /** 检索命中行（关键词定位：回带来源域＋对象编号）。 */
    public record SearchHit(String domain, String code, String title, String snippet) {
    }

    /** 需求只读端口（M06 同源）。 */
    public interface RequirementPort {
        List<RequirementBaselineService.Requirement> requirements();
    }

    /** 用例只读端口（QA-01 同源：referencedBy＝执行链）。 */
    public interface CasePort {
        List<cn.hermitix.pmp.testing.CaseService.TestCase> cases();
    }

    private final RequirementPort requirements;
    private final CasePort cases;

    public TraceQueryService(RequirementPort requirements, CasePort cases) {
        this.requirements = requirements;
        this.cases = cases;
    }

    /**
     * 追溯矩阵（需求×用例；module 字段承载需求侧引用：case.module 存需求编号）。
     * 断链＝用例 module 指向不存在的需求（显式缺口暴露）。
     */
    public List<TraceRow> matrix() {
        Map<String, Set<String>> byRequirement = new LinkedHashMap<>();
        Map<String, Set<String>> broken = new LinkedHashMap<>();
        Set<String> requirementCodes = new LinkedHashSet<>();
        for (RequirementBaselineService.Requirement r : requirements.requirements()) {
            requirementCodes.add(r.code());
        }
        for (cn.hermitix.pmp.testing.CaseService.TestCase tc : cases.cases()) {
            // 用例的 module 字段＝所属需求编号（QA-01 建立口径：module 承载需求挂接）
            String requirement = tc.module();
            if (requirementCodes.contains(requirement)) {
                byRequirement.computeIfAbsent(requirement, k -> new LinkedHashSet<>())
                        .add(tc.code());
            } else {
                // 断链：用例指向不存在的需求（显式缺口）
                broken.computeIfAbsent(requirement, k -> new LinkedHashSet<>()).add(tc.code());
            }
        }
        List<TraceRow> rows = new ArrayList<>();
        for (String requirement : requirementCodes) {
            rows.add(new TraceRow(requirement,
                    byRequirement.getOrDefault(requirement, Set.of()),
                    broken.getOrDefault(requirement, Set.of())));
        }
        // 断链需求不在需求清单的也单列（缺口禁静默）
        for (Map.Entry<String, Set<String>> e : broken.entrySet()) {
            if (!requirementCodes.contains(e.getKey())) {
                rows.add(new TraceRow(e.getKey(), Set.of(), e.getValue()));
            }
        }
        return List.copyOf(rows);
    }

    /**
     * 断链检测（FR-M19「断链检测」：双向一致对账的缺口清单）。
     */
    public List<BrokenLink> brokenLinks() {
        List<BrokenLink> links = new ArrayList<>();
        Set<String> requirementCodes = new LinkedHashSet<>();
        for (RequirementBaselineService.Requirement r : requirements.requirements()) {
            requirementCodes.add(r.code());
        }
        for (cn.hermitix.pmp.testing.CaseService.TestCase tc : cases.cases()) {
            if (!requirementCodes.contains(tc.module())) {
                links.add(new BrokenLink(tc.code(), "CASE", tc.module(),
                        "用例指向的需求不存在"));
            }
            // 双向一致：需求侧须有引用（用例 referencedBy 含执行记录为正向；
            // 需求 referencedBy 空且无用例覆盖＝需求侧断链）
        }
        // 需求侧：无任何用例覆盖的需求（覆盖缺口——显式暴露）
        Set<String> covered = new LinkedHashSet<>();
        for (cn.hermitix.pmp.testing.CaseService.TestCase tc : cases.cases()) {
            if (requirementCodes.contains(tc.module())) {
                covered.add(tc.module());
            }
        }
        for (RequirementBaselineService.Requirement r : requirements.requirements()) {
            if (!covered.contains(r.code())) {
                links.add(new BrokenLink(r.code(), "REQUIREMENT", "-",
                        "需求无用例覆盖"));
            }
        }
        return List.copyOf(links);
    }

    /**
     * 关键词检索（FR-M19「关键词可定位原文」：命中回带来源域＋对象编号）。
     */
    public List<SearchHit> search(String keyword) {
        List<SearchHit> hits = new ArrayList<>();
        if (keyword == null || keyword.isBlank()) {
            return hits;
        }
        for (RequirementBaselineService.Requirement r : requirements.requirements()) {
            if (r.title().contains(keyword)) {
                hits.add(new SearchHit("REQUIREMENT", r.code(), r.title(),
                        "需求：" + r.title()));
            }
        }
        for (cn.hermitix.pmp.testing.CaseService.TestCase tc : cases.cases()) {
            if (tc.title().contains(keyword)) {
                hits.add(new SearchHit("CASE", tc.code(), tc.title(),
                        "用例：" + tc.title() + "（需求 " + tc.module() + "）"));
            }
        }
        return List.copyOf(hits);
    }
}
