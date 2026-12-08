package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.mgmt.CollaborationService;
import java.util.List;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

interface IterationJpaRepository extends JpaRepository<CollaborationEntities.IterationEntity, String> {
}

interface BoardCardJpaRepository extends JpaRepository<CollaborationEntities.BoardCardEntity, String> {

    List<CollaborationEntities.BoardCardEntity> findByIterationCode(String iterationCode);

    void deleteByIterationCode(String iterationCode);
}

interface WorkHourJpaRepository extends JpaRepository<CollaborationEntities.WorkHourEntity, String> {
}

interface MinutesJpaRepository extends JpaRepository<CollaborationEntities.MinutesEntity, String> {
}

interface StickyNoteJpaRepository extends JpaRepository<CollaborationEntities.StickyNoteEntity, String> {

    List<CollaborationEntities.StickyNoteEntity> findByIterationCode(String iterationCode);
}

interface WorkReportJpaRepository extends JpaRepository<CollaborationEntities.WorkReportEntity, String> {
}

/**
 * QA-33：协作域 JPA 适配器（Q1 模式扩展至 QA-28 细项）。
 * 启用开关：hermitix.persistence.collab=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.collab", havingValue = "jpa")
// 事务边界：replaceBoard 走派生删除查询（deleteByIterationCode），无事务则 remove 不可靠。
@Transactional
public class CollaborationJpaAdapter implements CollaborationService.Repository {

    private final IterationJpaRepository iterations;
    private final BoardCardJpaRepository cards;
    private final WorkHourJpaRepository workHours;
    private final MinutesJpaRepository minutes;
    private final StickyNoteJpaRepository stickies;
    private final WorkReportJpaRepository reports;

    public CollaborationJpaAdapter(IterationJpaRepository iterations,
            BoardCardJpaRepository cards, WorkHourJpaRepository workHours,
            MinutesJpaRepository minutes, StickyNoteJpaRepository stickies,
            WorkReportJpaRepository reports) {
        this.iterations = iterations;
        this.cards = cards;
        this.workHours = workHours;
        this.minutes = minutes;
        this.stickies = stickies;
        this.reports = reports;
    }

    @Override
    public void putMinutes(String meetingCode, String minutesDocCode) {
        CollaborationEntities.MinutesEntity e = new CollaborationEntities.MinutesEntity();
        e.meetingCode = meetingCode;
        e.minutesDocCode = minutesDocCode;
        minutes.save(e);
    }

    @Override
    public Optional<String> findMinutes(String meetingCode) {
        return minutes.findById(meetingCode).map(e -> e.minutesDocCode);
    }

    @Override
    public Optional<CollaborationService.Iteration> findIteration(String code) {
        return iterations.findById(code).map(e -> new CollaborationService.Iteration(
                e.code, e.name, e.stage, e.at));
    }

    @Override
    public void putIteration(CollaborationService.Iteration iteration) {
        CollaborationEntities.IterationEntity e = new CollaborationEntities.IterationEntity();
        e.code = iteration.code();
        e.name = iteration.name();
        e.stage = iteration.stage();
        e.at = iteration.at();
        iterations.save(e);
    }

    @Override
    public List<CollaborationService.Iteration> iterations() {
        return iterations.findAll().stream()
                .map(e -> new CollaborationService.Iteration(e.code, e.name, e.stage, e.at))
                .toList();
    }

    @Override
    public void replaceBoard(String iterationCode, List<CollaborationService.BoardCard> incoming) {
        cards.deleteByIterationCode(iterationCode);
        for (CollaborationService.BoardCard card : incoming) {
            CollaborationEntities.BoardCardEntity e = new CollaborationEntities.BoardCardEntity();
            e.id = card.id();
            e.iterationCode = card.iterationCode();
            e.column = card.column();
            e.title = card.title();
            cards.save(e);
        }
    }

    @Override
    public List<CollaborationService.BoardCard> board(String iterationCode) {
        return cards.findByIterationCode(iterationCode).stream()
                .map(e -> new CollaborationService.BoardCard(e.id, e.iterationCode,
                        e.column, e.title))
                .toList();
    }

    @Override
    public void putWorkHour(CollaborationService.WorkHour hour) {
        CollaborationEntities.WorkHourEntity e = new CollaborationEntities.WorkHourEntity();
        e.id = hour.id();
        e.iterationCode = hour.iterationCode();
        e.person = hour.person();
        e.hours = hour.hours();
        workHours.save(e);
    }

    @Override
    public List<CollaborationService.WorkHour> workHours() {
        return workHours.findAll().stream()
                .map(e -> new CollaborationService.WorkHour(e.id, e.iterationCode,
                        e.person, e.hours))
                .toList();
    }

    @Override
    public void putSticky(CollaborationService.StickyNote sticky) {
        CollaborationEntities.StickyNoteEntity e = new CollaborationEntities.StickyNoteEntity();
        e.id = sticky.id();
        e.iterationCode = sticky.iterationCode();
        e.content = sticky.content();
        e.pinned = sticky.pinned();
        e.author = sticky.author();
        e.at = sticky.at();
        stickies.save(e);
    }

    @Override
    public Optional<CollaborationService.StickyNote> findSticky(String stickyId) {
        return stickies.findById(stickyId).map(e -> new CollaborationService.StickyNote(
                e.id, e.iterationCode, e.content, e.pinned, e.author, e.at));
    }

    @Override
    public List<CollaborationService.StickyNote> stickiesByIteration(String iterationCode) {
        return stickies.findByIterationCode(iterationCode).stream()
                .map(e -> new CollaborationService.StickyNote(e.id, e.iterationCode,
                        e.content, e.pinned, e.author, e.at))
                .sorted(java.util.Comparator.comparing(
                        CollaborationService.StickyNote::pinned).reversed())
                .toList();
    }

    @Override
    public void putReport(CollaborationService.WorkReport report) {
        CollaborationEntities.WorkReportEntity e = new CollaborationEntities.WorkReportEntity();
        e.id = report.id();
        e.iterationCode = report.iterationCode();
        e.person = report.person();
        e.content = report.content();
        e.at = report.at();
        reports.save(e);
    }

    @Override
    public List<CollaborationService.WorkReport> reports() {
        return reports.findAll().stream()
                .map(e -> new CollaborationService.WorkReport(e.id, e.iterationCode,
                        e.person, e.content, e.at))
                .toList();
    }
}
