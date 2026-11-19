package com.bb_docs.hermitix.orbit.script;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.common.Timestamps;
import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.DataAccess;
import com.bb_docs.hermitix.orbit.data.FileStore;
import com.bb_docs.hermitix.orbit.policy.RowFilter;
import com.bb_docs.hermitix.orbit.security.Authenticator;
import com.bb_docs.hermitix.orbit.security.PasswordHasher;
import com.bb_docs.hermitix.orbit.web.ServerRequest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 脚本上下文：平台注入给脚本的**全部能力**——请求、数据、当前用户与返回助手。
 *
 * <p>脚本函数签名统一为 `def handle(context)`，返回 `context.ok(..)` / `context.page(..)` /
 * `context.error(..)` 或任意可序列化对象（后端按统一信封包一层）。脚本**不依赖任何框架**：只有这个对象。</p>
 *
 * <p>取值速查：`ctx.request.param('keyword')` / `ctx.request.intParam('pageNum', 1)` /
 * `ctx.request.pathVar('id')` / `ctx.request.body()` / `ctx.db.list(...)` / `ctx.db.page(...)` /
 * `ctx.user?.username` / `ctx.pageNum` / `ctx.pageSize`。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class ScriptContext {

    /** bcrypt 无状态，全进程一份即可（每次 new 只是重新读一遍代价因子） */
    private static final PasswordHasher PASSWORDS = new PasswordHasher();

    /** 请求输入 */
    public ServerRequest request;
    /** 数据访问（参数化 SQL 之上的顺手封装：list / one / count / insert / execute / tx / page） */
    public DataAccess db;
    /** 文件存储（上传的大文件走磁盘，不进库）：save / read / delete */
    public FileStore files;
    /**
     * 缓存（热读的小结果，如权限表）：get / put / evict / backend。
     *
     * <p><b>改完数据要失效</b>：自己写入了某份被缓存的数据后，调用
     * {@code ctx.cache.evict(键)}，别干等 TTL。接口处理器里非空；请求后钩子 / 事件处理器里为 null。</p>
     */
    public CacheStore cache;
    /** 当前用户：null 表示匿名；形如 `[userId, username, roles:[...], permissions:[...]]` */
    public Map<String, Object> user;
    /**
     * 当前**项目**（工作空间）：非项目级接口为 null；形如
     * `[id, slug, name, systemId, visibility, role]`（role 为当前用户在该项目的角色）。
     */
    public Map<String, Object> project;
    /** 当前**工作类型**（functional / performance / automation / security）；未指定为 null */
    public String workType;
    /**
     * 响应摘要：**只有请求后钩子**里非空（`{status, code, success, durationMs}`）。
     * 普通接口脚本拿不到它——脚本负责产生响应，不该再去读响应。
     */
    public Map<String, Object> response;
    /** 领域事件发布口：插件用它广播事件（事件名是插件间的字符串约定，内核不解释） */
    public EventPublisher events;
    /** 当前**事件名**：只有实现了 {@code EventHandler} 的处理器里非空 */
    public String event;
    /** 当前**事件载荷**：只有实现了 {@code EventHandler} 的处理器里非空 */
    public Map<String, Object> payload;
    /** 行级过滤谓词注册表：脚本主动调用 {@link #rowFilter(String, String)} 取得 WHERE 片段。 */
    public RowFilter rowFilter;

    public ScriptContext(DataAccess db) {
        this(db, null, null);
    }

    public ScriptContext(DataAccess db, FileStore files) {
        this(db, files, null);
    }

    public ScriptContext(DataAccess db, FileStore files, CacheStore cache) {
        this.db = db;
        this.files = files;
        this.cache = cache;
        this.rowFilter = new RowFilter();
    }

    /** 当前页码（查询参数 `pageNum`，默认 1）。 */
    public int getPageNum() {
        return Math.max(1, request.intParam("pageNum", 1));
    }

    /** 每页条数（查询参数 `pageSize`，默认 20、上限 100）。 */
    public int getPageSize() {
        return Math.min(100, Math.max(1, request.intParam("pageSize", 20)));
    }

    /**
     * 按 **key** 取外部 **SQL 目录**里的语句（源码里不含任何 SQL 字面量）。
     *
     * <p>SQL 住在各插件 / 内核的 `sql/*.sql` 资源里，key 形如 `note.list`（内核用 `kernel.*`）。动态 SQL
     * 也入目录：基础语句与可选片段各占一条 key，这里只做 key 拼接。见
     * {@link com.bb_docs.hermitix.orbit.data.SqlCatalog}。用法：`ctx.db.list(ctx.sql("note.list"), params)`。</p>
     */
    public String sql(String key) {
        return com.bb_docs.hermitix.orbit.data.SqlCatalog.sql(key);
    }

    /**
     * 路径变量里的数字 ID（默认取名为 `id` 的变量）。
     *
     * <p>脚本不直接依赖宿主类，所以「解析 + 校验」放在这里：非法时抛**参数校验失败**（1001），
     * 而不是让它变成 500——路径参数写错是调用方的问题。</p>
     */
    public long pathId() {
        return pathId("id");
    }

    /** 路径变量里的数字 ID。 */
    public long pathId(String name) {
        String raw = request.pathVar(name);
        if (raw == null || !raw.matches("-?\\d+")) {
            throw ApiException.invalid("路径参数 " + name + " 必须是数字");
        }
        return Long.parseLong(raw);
    }

    /**
     * 当前**项目 id**（按工作空间的隔离键）。
     *
     * <p>非项目级接口调用即报错：插件脚本忘了「按项目隔离」时应当**显式失败**，
     * 而不是静默地查全表、把别项目的数据也带出来。</p>
     */
    public long requireProjectId() {
        if (project == null) {
            throw ApiException.business("该接口必须在项目路径下调用：/api/v1/projects/{projectSlug}/...");
        }
        return ((Number) project.get("id")).longValue();
    }

    /** 当前**工作类型**；未指定时同样显式报错（见 {@link #requireProjectId()}）。 */
    public String requireWorkType() {
        if (workType == null || workType.isEmpty()) {
            throw ApiException.business("该接口必须指定工作类型：/api/v1/projects/{projectSlug}/{workType}/...");
        }
        return workType;
    }

    /** 当前时间（`yyyy-MM-dd HH:mm:ss`）；同理，时间也从上下文取，脚本不碰宿主类。 */
    public String now() {
        return Timestamps.now();
    }

    /**
     * 口令哈希（bcrypt）。
     *
     * <p>同理放在这里：脚本不 import 宿主类，且**密码学相关的实现只此一份**——
     * 各插件各写一套哈希，迟早会有一套是错的。</p>
     */
    public String hashPassword(String rawPassword) {
        return PASSWORDS.hash(rawPassword);
    }

    /**
     * 当前用户是否**平台管理员**（内核锚定的 `ADMIN` 角色）。
     *
     * <p>内核管理面接口一律用它判定，而**不引用任何权限码**：权限码由业务插件声明，内核用它判定就会
     * 「没有 rbac 时连管理员都装不了插件」——管理面自锁，本项目真实发生过。角色 `ADMIN` 锚定在内核，
     * 首个注册用户即具备，故零插件时依然可用（见 `内核管理面与零插件形态设计.md` R1）。</p>
     */
    public boolean isAdmin() {
        Object roles = user == null ? null : user.get("roles");
        return roles instanceof List && ((List<?>) roles).contains(Authenticator.ADMIN_ROLE);
    }

    /**
     * 行级过滤：按当前工作空间与当前用户，拼出可加到查询 WHERE 后的片段与绑定参数。
     *
     * <p>脚本在列表查询里主动调用，把「只看本人 / 本部门」等行级过滤条件拼到 SQL 里：
     * <pre>{@code
     * String where = ctx.sql("defect.list.where");
     * for (RowFilter.Result r : ctx.rowFilter("defect", "d")) {
     *     where += " AND " + r.fragment;
     *     params.addAll(r.params);
     * }
     * </pre>
     *
     * <p>非项目级请求、无当前用户时返回空列表（不加过滤）；管理员调用时由脚本自行决定是否
     * 应用（本引擎不做特殊处理，交给脚本判断）。</p>
     *
     * @param table 被操作实体表名，如 {@code defect}
     * @param alias 表别名，如 {@code d}（可为空，表示直接用表名）
     * @return 可拼到 WHERE 后的片段列表
     */
    public List<RowFilter.Result> rowFilter(String table, String alias) {
        return rowFilter.evaluate(this, table, alias);
    }

    /** 要求平台管理员，否则抛 403；配合 {@link #isAdmin()} 给内核管理面接口做统一拦截。 */
    public void requireAdmin() {
        if (!isAdmin()) {
            throw ApiException.forbidden("需要平台管理员权限");
        }
    }

    /**
     * 发布一个领域事件（如 `perf.execution.changed`）。
     *
     * <p>**无人订阅时什么都不发生**；监听方出错也**不会**让本次请求失败（宿主只记警告）。
     * 因此插件可以放心地"广播出去"，由关心它的插件去接。</p>
     */
    public void publish(String event, Map<String, Object> payload) {
        if (events != null) {
            events.publish(event, payload);
        }
    }

    /** 成功信封。 */
    public Map<String, Object> ok(Object data) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("code", 0);
        envelope.put("message", "success");
        envelope.put("data", data);
        return envelope;
    }

    /** 分页信封（载体与前端 `PageData` 对齐：list / total / pageSize）。 */
    public Map<String, Object> page(List<?> rows, long total, int size) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("list", rows);
        data.put("total", total);
        data.put("pageSize", size);
        return ok(data);
    }

    /** 错误信封。 */
    public Map<String, Object> error(int code, String message) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("code", code);
        envelope.put("message", message);
        envelope.put("data", null);
        return envelope;
    }
}
