package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.testing.CaseReviewService;
import cn.hermitix.pmp.testing.CaseService;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;

interface TestCaseJpaRepository extends JpaRepository<TestCaseEntity, String> {
}

interface CaseVersionJpaRepository extends JpaRepository<CaseVersionEntity, String> {

    List<CaseVersionEntity> findByCaseCode(String caseCode);
}

interface ExecutionJpaRepository extends JpaRepository<ExecutionEntity, String> {

    List<ExecutionEntity> findByCaseCode(String caseCode);
}

interface CaseReviewJpaRepository extends JpaRepository<CaseReviewEntity, String> {
}

/**
 * Q1-P3：testing 域 JPA 适配器（CaseService.Repository＋CaseReviewService.ReviewPort 双端口合一）。
 * 启用开关：hermitix.persistence.testing=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.testing", havingValue = "jpa")
class TestingJpaAdapter implements CaseService.Repository, CaseReviewService.ReviewPort,
        CaseReviewService.CaseStatusPort {
    private final TestCaseJpaRepository cases;
    private final CaseVersionJpaRepository versions;
    private final ExecutionJpaRepository executions;
    private final CaseReviewJpaRepository reviews;

    TestingJpaAdapter(TestCaseJpaRepository cases, CaseVersionJpaRepository versions,
            ExecutionJpaRepository executions, CaseReviewJpaRepository reviews) {
        this.cases = cases;
        this.versions = versions;
        this.executions = executions;
        this.reviews = reviews;
    }

    private static Set<String> csvToSet(String csv) {
        Set<String> set = new LinkedHashSet<>();
        if (csv != null && !csv.isBlank()) {
            set.addAll(Arrays.asList(csv.split(",")));
        }
        return set;
    }

    private static List<CaseService.CaseStep> csvToSteps(String csv) {
        List<CaseService.CaseStep> steps = new ArrayList<>();
        if (csv == null || csv.isBlank()) {
            return steps;
        }
        for (String part : csv.split("\\|")) {
            String[] f = part.split(";", -1);
            if (f.length == 3) {
                steps.add(new CaseService.CaseStep(Integer.parseInt(f[0]), f[1], f[2]));
            }
        }
        return steps;
    }

    private static String stepsToCsv(List<CaseService.CaseStep> steps) {
        return steps.stream()
                .map(s -> s.seq() + ";" + s.action().replace(";", ",").replace("|", "/")
                        + ";" + s.expected().replace(";", ",").replace("|", "/"))
                .collect(Collectors.joining("|"));
    }

    @Override
    public List<CaseService.TestCase> cases() {
        return cases.findAll().stream().map(e -> new CaseService.TestCase(e.code,
                e.title, e.module, e.projectCode, e.currentVersion,
                CaseService.CaseStatus.valueOf(e.status), csvToSet(e.referencedByCsv))).toList();
    }

    @Override
    public Optional<CaseService.TestCase> findCase(String code) {
        return cases.findById(code).map(e -> new CaseService.TestCase(e.code, e.title,
                e.module, e.projectCode, e.currentVersion, CaseService.CaseStatus.valueOf(e.status),
                csvToSet(e.referencedByCsv)));
    }

    @Override
    public void putCase(CaseService.TestCase testCase) {
        TestCaseEntity e = new TestCaseEntity();
        e.code = testCase.code();
        e.title = testCase.title();
        e.module = testCase.module();
        e.projectCode = testCase.projectCode();
        e.currentVersion = testCase.currentVersion();
        e.status = testCase.status().name();
        e.referencedByCsv = String.join(",", testCase.referencedBy());
        cases.save(e);
    }

    @Override
    public List<CaseService.CaseVersion> versions(String caseCode) {
        return versions.findByCaseCode(caseCode).stream()
                .map(e -> new CaseService.CaseVersion(e.caseCode, e.version, e.note,
                        e.author, e.at, csvToSteps(e.stepsCsv)))
                .sorted((a, b) -> Integer.compare(a.version(), b.version())).toList();
    }

    @Override
    public void putVersion(CaseService.CaseVersion v) {
        CaseVersionEntity e = new CaseVersionEntity();
        e.id = v.caseCode() + "/v" + v.version();
        e.caseCode = v.caseCode();
        e.version = v.version();
        e.note = v.note();
        e.author = v.author();
        e.at = v.at();
        e.stepsCsv = stepsToCsv(v.steps());
        versions.save(e);
    }

    @Override
    public List<CaseService.ExecutionRecord> executions(String caseCode) {
        return executions.findByCaseCode(caseCode).stream()
                .map(e -> new CaseService.ExecutionRecord(e.id, e.caseCode,
                        e.caseVersion, CaseService.ExecutionVerdict.valueOf(e.verdict),
                        e.executor, e.at)).toList();
    }

    @Override
    public void putExecution(CaseService.ExecutionRecord r) {
        ExecutionEntity e = new ExecutionEntity();
        e.id = r.id();
        e.caseCode = r.caseCode();
        e.caseVersion = r.caseVersion();
        e.verdict = r.verdict().name();
        e.executor = r.executor();
        e.at = r.at();
        executions.save(e);
    }

    @Override
    public Optional<CaseReviewService.Review> findReview(String caseCode) {
        return reviews.findById(caseCode).map(e -> new CaseReviewService.Review(
                e.caseCode, CaseReviewService.ReviewStatus.valueOf(e.status),
                e.reviewer, e.comment, e.at));
    }

    @Override
    public void putReview(CaseReviewService.Review review) {
        CaseReviewEntity e = new CaseReviewEntity();
        e.caseCode = review.caseCode();
        e.status = review.status().name();
        e.reviewer = review.reviewer();
        e.comment = review.comment();
        e.at = review.at();
        reviews.save(e);
    }
}
