package cn.hermitix.pmp.access;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * 工作台布局自定义（QA-20 切片；FR-M30「拖拽调整面板位置与大小，保存与恢复个人布局偏好；
 * 布局按响应式断点分别记录；损坏或版本不匹配回落默认布局，页面不得白屏」——横切新增）。
 *
 * <p>反例的机器化落点：
 * <ul>
 *   <li>断点独立（{@link #save}：desktop/mobile 断点分键存储——切换互不覆盖）；</li>
 *   <li>损坏回落默认（{@link #load}：JSON 解析失败/版本不符→DEFAULT_LAYOUT，禁抛错白屏）；</li>
 *   <li>恢复上次保存与重置默认均生效（{@link #reset}：重置后 load 回默认）。</li>
 * </ul>
 */
public final class LayoutService {
    /** 布局版本（数据版本不符回落默认）。 */
    public static final String LAYOUT_VERSION = "v1";

    /** 默认布局（损坏/版本不符回落目标）。 */
    public static final String DEFAULT_LAYOUT = "{\"version\":\"v1\",\"panels\":[{\"id\":\"home\",\"x\":0,\"y\":0,\"w\":6,\"h\":4},{\"id\":\"dashboard\",\"x\":6,\"y\":0,\"w\":6,\"h\":4}]}";

    /** 保存的布局（用户×断点唯一）。 */
    public record Layout(String user, String breakpoint, String layoutJson, Instant savedAt) {
    }

    /** 存储端口（用户×断点唯一键）。 */
    public interface Repository {
        Optional<Layout> find(String user, String breakpoint);

        void put(Layout layout);

        void delete(String user, String breakpoint);
    }

    private final Repository repository;
    private final Instant now;

    public LayoutService(Repository repository) {
        this(repository, Instant.now());
    }

    public LayoutService(Repository repository, Instant now) {
        this.repository = repository;
        this.now = now;
    }

    /**
     * 保存布局（反例：断点独立——desktop/mobile 分键互不覆盖）。
     */
    public Layout save(String user, String breakpoint, String layoutJson)
            throws RejectedException {
        if (layoutJson == null || layoutJson.isBlank()) {
            throw new RejectedException(RejectedException.Reason.MISSING_LAYOUT);
        }
        Layout layout = new Layout(user, breakpoint, layoutJson, now);
        repository.put(layout);
        return layout;
    }

    /**
     * 加载布局（反例：损坏或版本不符回落默认——**禁抛错白屏**；未保存也回默认）。
     */
    public String load(String user, String breakpoint) {
        Optional<Layout> saved = repository.find(user, breakpoint);
        if (saved.isEmpty()) {
            return DEFAULT_LAYOUT;
        }
        String json = saved.get().layoutJson();
        // 损坏/版本不符回落默认（禁抛错——FR-M30「页面不得白屏或报错中断」）
        if (!isValidLayout(json)) {
            return DEFAULT_LAYOUT;
        }
        return json;
    }

    private boolean isValidLayout(String json) {
        if (json == null || !json.contains("\"version\"")) {
            return false;
        }
        if (!json.contains("\"version\":\"" + LAYOUT_VERSION + "\"")
                && !json.contains("\"version\": \"" + LAYOUT_VERSION + "\"")) {
            return false;  // 版本不符
        }
        return json.contains("\"panels\"");
    }

    /** 重置默认（删除保存；load 回默认）。 */
    public void reset(String user, String breakpoint) {
        repository.delete(user, breakpoint);
    }

    /** 拒绝（反例消息统一）。 */
    public static final class RejectedException extends Exception {
        private static final long serialVersionUID = 1L;

        public enum Reason {
            MISSING_LAYOUT
        }

        private final Reason reason;

        public RejectedException(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }
}
