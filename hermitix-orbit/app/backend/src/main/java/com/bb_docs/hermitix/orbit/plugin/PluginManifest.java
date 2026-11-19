package com.bb_docs.hermitix.orbit.plugin;

import java.util.List;
import java.util.Map;

/**
 * 插件清单（解析自插件包内的 `plugin.json`）。
 *
 * <p>去 Spring 后插件只是**脚本**：清单声明它的接口路由（`api`）、页面路由（`frontend`）、
 * 菜单（`menus`）、权限点（`permissions`）与建表脚本（`schema`）。
 * **代码里不写 URL、不写菜单、不写权限码——这些只在清单里**，改路由 / 菜单不必改脚本。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PluginManifest {

    /** 插件 id（目录名 / 包名，全局唯一） */
    public String id;
    /** 插件名称 */
    public String name;
    /** 版本 */
    public String version;
    /** 描述 */
    public String description;
    /** 提供方 */
    public String vendor;
    /**
     * 依赖的其它插件 id：依赖未满足时本插件跳过装载
     *
     * <p><b>不只是「在不在」的判定</b>（S-233，2026-11-08 用户指示「允许存在公共插件给其他插件导入使用」）：
     * 在 <b>jar 态</b>（部署到容器）每个插件一个独立 {@code URLClassLoader}，
     * 各插件的类**互相看不见** —— 故 {@code requires} 里的插件，其**类加载器会作为本插件
     * 类加载器的父加载器**（见 {@code PluginRuntime} 的拓扑装载），本插件才能
     * {@code import} 它的类。</p>
     *
     * <p>开发态（插件作为额外源码根编进同一应用）本来就能互相 import，
     * 串联对它是**无害的**（父加载器仍是应用类加载器）。</p>
     *
     * <p><b>硬门语义（不变）</b>：依赖未满足 ⇒ 本插件**整个不生效**（菜单、路由全消失）。
     * 故只用于「**没有它我就没法跑**」的依赖。</p>
     */
    public List<String> requires = List.of();

    /**
     * **类路径依赖**（S-233）：本插件要 {@code import} 谁的类，但**没有它也照常生效**。
     *
     * <p><b>与 {@link #requires} 的区别</b>：{@code requires} 是**硬门**（依赖不在 ⇒
     * 整个插件不生效，菜单路由全消失）；{@code imports} 是**软依赖**（依赖不在 ⇒
     * 本插件照常生效，只有**真正用到那条能力**的路径才报明确错误 1008）。</p>
     *
     * <p><b>为什么必须分开</b>：S-209 实测过——{@code requires: ["artifact"]} 让
     * 制品库一停用，**整个运维中心从菜单里消失**（可那些能力与制品毫无关系）。
     * 「能 import 它的类」与「没有它就不能活」是**两件事**，用一条声明表达不了。</p>
     *
     * <p>例：ops 要 import 制品库插件的 {@code ArtifactAvailability}（点用点检），
     * 但制品库停用时 ops 的节点管理、编排、池**照常可用**。</p>
     */
    public List<String> imports = List.of();

    /**
     * **本插件对外提供的公共 API**（S-233）：声明哪些能力可以被别的插件
     * {@code import} 使用（如 {@code artifact} 提供的制品库公共类）。
     *
     * <p><b>为什么单独声明、不靠 {@link #imports} 反推</b>：一个插件可能 import 了
     * 某个插件，但只用它的**内部实现**（不该算公共 API）；反过来也可能对外提供却不 import。
     * 两条声明**语义各自清楚</b>，不互相推导。</p>
     *
     * <p><b>公共 API 的纪律</b>：只增不改（与内核同纪律）——别的插件按当前版本编译，
     * 公共组件改 API 会让它们在运行期 {@code NoClassDefFoundError}。</p>
     */
    public List<String> provides = List.of();

    /**
     * **资源可见域**（S-98a）：本插件用哪一类资源——`PERF` / `MOCK` / `MIDDLEWARE` / …（可空＝通用）。
     *
     * <p>用来让「一组机器 + 池」这类**平台级资源**能按用途被**只看到自己相关的**：池/设备各标一个
     * `domains`（多值，空＝通用），插件声明自己是谁，前端按**取交集**过滤。**是数据**——改它不必重编译；
     * 内核只把它透传给前端（`GET /plugins/frontends`），不做任何语义判断。</p>
     */
    public String resourceDomain;

    /** 权限点：`[{code, name, type, parent?, sort?, description?}]` */
    public List<Map<String, Object>> permissions = List.of();
    /** 角色授权：角色码 → 权限码列表（由 rbac 插件同步进库） */
    public Map<String, List<String>> roleGrants = Map.of();

    /** 菜单：`[{key, title, icon?, order?, path, permission?, children?}]`（导航子集） */
    public List<Map<String, Object>> menus = List.of();
    /** 前端页面路由：`{routes: [{key, path, title?, permission?}]}`（全集，含不进导航的详情页） */
    public Map<String, Object> frontend = Map.of();

    /**
     * 接口路由：`[{method, path, script, permission?}]`。
     * `script` 相对插件根目录（如 `api/list.groovy`）；`permission` 为所需权限码（留空则登录即可）。
     */
    public List<Map<String, Object>> api = List.of();

    /**
     * 自带建表脚本：方言 → 相对插件根目录的路径（如 `{"mysql": "db/schema-mysql.sql"}`）。
     *
     * <p><b>兼容期字段</b>：P2 插件侧 Flyway 化（41 册 §3.2-4）后新插件一律用
     * {@code db/migration/Vn__*.sql}，由 {@code data.PluginSchemaMigrator} 执行；
     * 本段只在「老 jar/zip 插件（无 migration 目录）」时作为回退路径读取。</p>
     */
    public Map<String, String> schema = Map.of();

    /**
     * 钩子：时机 → 实现 {@code HookHandler} 的类全名（如 `{"afterRequest": "com.x.AuditHook"}`）。
     *
     * <p>内核只定义**时机**与调用约定，具体做什么由插件决定——这样「请求留痕」这类横切能力
     * 既能由插件提供，内核又不必依赖它（没插件时钩子为空，什么都不发生）。</p>
     */
    public Map<String, String> hookHandlers = Map.of();

    /**
     * 领域事件订阅：事件名 → 实现 {@code EventHandler} 的类全名
     * （如 `{"perf.execution.changed": "com.x.BoardPerfLink"}`）。
     *
     * <p>事件名是**插件之间的字符串约定**，内核只做投递、不解释语义；**没人订阅时发布什么也不发生**——
     * 「插件未启用 → 联动自然失效」由此成立，发布方也不必探测对方在不在。</p>
     */
    public Map<String, String> eventHandlers = Map.of();

    /** 前端页面路由列表（`frontend.routes`，缺省为空）。 */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getFrontendRoutes() {
        Object routes = frontend == null ? null : frontend.get("routes");
        return routes instanceof List ? (List<Map<String, Object>>) routes : List.of();
    }

    /**
     * **前端可摆放的「块」**（`frontend.blocks`，缺省为空）——S-232 P4。
     *
     * <p><b>块 = 页面组装的基本元素</b>：一个可复用的界面单元（列表 / 表单 / 详情 / 图表 / 树…），
     * 由插件提供，页面**配置**引用它并决定「摆成什么样」。</p>
     *
     * <p>与 {@code frontend.routes} 的区别：路由是「**一个页面**」（有自己的路径），
     * 块是「**页面里的一个零件**」（没有独立路径，被页面配置摆进版面）。</p>
     *
     * <p>块的形状：{@code {key, title, kind, path?, entity?, props?, permission?}}——
     * {@code kind} 取 {@code entity.list} / {@code entity.form} / {@code entity.detail} /
     * {@code chart} / {@code tree} / {@code markdown} / {@code custom}（**通用块**），
     * 或指向插件自己组件的 {@code custom}（**逃生舱**：复杂页面仍走老路）。</p>
     */
    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> getFrontendBlocks() {
        Object blocks = frontend == null ? null : frontend.get("blocks");
        return blocks instanceof List ? (List<Map<String, Object>>) blocks : List.of();
    }

    /**
     * 首页**数据看板**贡献的报表小组件：`[{key, title, kind, sql, order?, days?}]`。
     *
     * <p>{@code kind} 取 `stat`（标签值对，做 KPI 磁贴）/ `bar`（标签值对，条形）/ `line`（`x,y[,series]` 折线）/
     * `table`（行透传）；{@code sql} 是**本插件 SQL 目录里的 key**（内核不硬编码任何业务表）；
     * {@code days} 可选——给了就按「近 N 天」把截止日期作为 `?` 参数传入（避免各方言 `now()` 差异）。</p>
     */
    public List<Map<String, Object>> dashboard = List.of();

    /**
     * 项目级**数据看板**贡献的报表小组件：`[{key, title, kind, sql, order?}]`（与 {@link #dashboard} 同形，
     * 唯一区别是 {@code sql} 接受一个 {@code ?}＝项目 id，内核按当前项目执行）。
     *
     * <p>见 {@code DashboardRoutes#reportProject(long)}；内核不硬编码任何业务表，「首页/项目页展示
     * 哪些维度」由各插件自己决定。</p>
     */
    public List<Map<String, Object>> projectDashboard = List.of();

    /**
     * 定时任务：`[{key, cron, handler}]`。`cron` 是 **Quartz 表达式**（6 段：秒 分 时 日 月 周），
     * `handler` 为实现 {@code ScheduledTaskHandler} 的类全名。内核的 {@code TaskScheduler} 按 cron 到点回调
     * （`ctx.db` 可用、无请求 / 无用户）。**没人声明就没有任务**——与钩子 / 事件同一套「插件不装则能力不存在」。
     */
    public List<Map<String, Object>> scheduledTasks = List.of();

    /**
     * 处理器**短 key** 注册：键是语言无关标识（{@code <插件id>.<处理器名>}）、值是实现类全名。
     *
     * <p>与 {@code api[].handler} 等字段的两种写法对应（详见 {@link PluginSupport}）：
     * 清单可以把 {@code handler} 写成短 key，再在这里登记它指向哪个类；没登记就按 FQCN 反射。
     * 一条声明可被多个路由复用（典型如 ops 的四个 HTTP 方法共用一个 handler 类）。</p>
     *
     * <pre>
     * "handlerKeys": { "ops.nodeHandler": "com.bb_docs.hermitix.orbit.ops.OpsNodeHandler" }
     * </pre>
     */
    public Map<String, String> handlerKeys = Map.of();
}
