package cn.hermitix.pmp.infra;

import cn.hermitix.pmp.access.LayoutService;
import java.util.Optional;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

interface LayoutJpaRepository extends JpaRepository<LayoutEntities.LayoutEntity, String> {

    java.util.Optional<LayoutEntities.LayoutEntity> findByUserAndBreakpoint(String user,
            String breakpoint);

    void deleteByUserAndBreakpoint(String user, String breakpoint);
}

/**
 * QA-41：布局域 JPA 适配器（Q1 模式扩展）。
 * 启用开关：hermitix.persistence.layout=jpa（缺省 memory）。
 */
@Component
@ConditionalOnProperty(name = "hermitix.persistence.layout", havingValue = "jpa")
// 事务边界：Spring Data 派生删除查询（deleteBy…）无自带事务，缺事务时 remove 不可靠——
// 2026-12-08 治理批：真实执行 IT 后暴露（原实现只在内存模式跑过，删除路径从未落库验证）。
@Transactional
public class LayoutJpaAdapter implements LayoutService.Repository {

    private final LayoutJpaRepository layouts;

    public LayoutJpaAdapter(LayoutJpaRepository layouts) {
        this.layouts = layouts;
    }

    private static String key(String user, String breakpoint) {
        return user + "|" + breakpoint;
    }

    @Override
    public Optional<LayoutService.Layout> find(String user, String breakpoint) {
        return layouts.findByUserAndBreakpoint(user, breakpoint)
                .map(e -> new LayoutService.Layout(e.user, e.breakpoint, e.layoutJson,
                        e.savedAt));
    }

    @Override
    public void put(LayoutService.Layout layout) {
        // 复合键 upsert（先删后存）
        layouts.deleteByUserAndBreakpoint(layout.user(), layout.breakpoint());
        LayoutEntities.LayoutEntity e = new LayoutEntities.LayoutEntity();
        e.layoutKey = key(layout.user(), layout.breakpoint());
        e.user = layout.user();
        e.breakpoint = layout.breakpoint();
        e.layoutJson = layout.layoutJson();
        e.savedAt = layout.savedAt();
        layouts.save(e);
    }

    @Override
    public void delete(String user, String breakpoint) {
        layouts.deleteByUserAndBreakpoint(user, breakpoint);
    }
}
