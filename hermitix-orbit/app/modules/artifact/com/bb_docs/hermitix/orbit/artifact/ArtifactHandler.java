package com.bb_docs.hermitix.orbit.artifact;

import com.bb_docs.hermitix.orbit.common.ApiException;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.security.Authenticator;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.RawBytes;
import com.bb_docs.hermitix.orbit.web.MultiPartForm;
import com.bb_docs.hermitix.orbit.web.UploadRoutes;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * **制品库**：平台统一管「可下发到目标机的包」——压测引擎（JMeter / JDK）、挡板（disguiser jar）、
 * 以及任何「上传一次、按需下发」的东西。用户 2026-11-01 的原话：「需要有制品库的功能点，
 * 压测引擎、挡板、jdk 等都应该上传到制品库」。
 *
 * <p><b>它是公共组件插件，不是内核能力</b>（S-166 回退，2026-11-06）。此前这些包散在三处，
 * 2026-11-01 把它们收敛成**内核**的 {@code sys_artifact} + {@code kernel.artifact.*}；
 * 用户随即指出「制品库不应该下沉到内核 / 公共的能力应该实现公共组件 / 内核应该稳定不可变」，
 * 于是在此改回来：表 {@code artifact}、SQL 目录 {@code artifact.*}、本处理器，
 * 全部住在 {@code app/modules/artifact/}。</p>
 *
 * <p>需要制品的域（ops / spec-performance）**按 {@code artifact.*} 的 SQL key 引用**本插件的目录。
 * 制品库不在时，**只有真正用到制品的那几条路径报错**（ops 的制品接口、perf 的引擎上传），
 * 消费方的其它能力照常——不是整个域塌掉。</p>
 *
 * <p><b>为什么不用清单的 {@code requires: ["artifact"]}</b>：{@code requires} 是**插件级**硬门，
 * 依赖不满足会让**整个消费插件不生效**（ops 的运维中心菜单、perf 在项目看板上的性能段
 * 全都跟着消失）——可那些能力与制品毫无关系，粒度太粗、误伤太大。故改成
 * 「<b>点用点检</b>」：在用到制品的那条路径上按 SQL key 判定，缺则回**明确错误**（S-209）。</p>
 *
 * <p><b>为什么不再是内核</b>：判据是「零插件时，平台还做得成它该做的事吗」。答「做得成」——
 * 零插件时没有任何制品要管，也没有任何事情因此瘫痪。此前 S-166 用的理由是「制品跨域共用」，
 * 那个理由不成立：**调用形态会涨落，内核不该跟着涨落**。</p>
 *
 * <p>接口清单（路径与内核版**逐字相同**——前端页面与目标机上的编排命令都在打这些路径，
 * 改路径等于打断正在跑的东西）：</p>
 * <ol>
 *   <li>{@code GET  /api/v1/artifacts} —— 列表（平台级，可按 category 过滤）；</li>
 *   <li>{@code POST /api/v1/artifacts} —— 上传（multipart：{@code file} + {@code category/name/version/description}）；
 *       落 {@link com.bb_docs.hermitix.orbit.data.FileStore} → 记一行 {@code artifact}（含**匿名下载令牌**）；</li>
 *   <li>{@code GET  /api/v1/artifacts/{id}} —— **单体读**（详情，含匿名下载令牌、不含存储键）。
 *       挡板「部署」按实例绑定的制品 id 取令牌下发给目标机用它——原先这条在 ops 的壳里
 *       （{@code GET /ops/artifacts/{id}}），S-226 把运维制品合并进制品库后**搬到这里**；</li>
 *   <li>{@code DELETE /api/v1/artifacts/{id}} —— 删除（**软删**：保留行、令牌随之失效）；</li>
 *   <li>{@code GET  /api/v1/artifacts/categories} —— **合法分类清单**（读分类目录表；S-275 起无内置预置）。
 *       加这条是因为前端原来把类别**写死**在代码里：管理员在配置里加了新类别，界面上看不到、
 *       选不了、也传不上去——「支持自定义类型」就落了个空。分类清单**由后端说了算**，
 *       前端只负责显示；</li>
 *   <li>{@code GET  /api/v1/artifacts/{id}/download} —— 登录态下载（给前端，原样字节）；</li>
 *   <li>GET  {@code /api/v1/public/library/\{token\}} —— **匿名**下载（给目标机上的编排命令 {@code curl}）；
 *       目标机上没有平台 JWT，**令牌本身就是授权**。</li>
 * </ol>
 *
 * <p><b>公开端点为什么叫 {@code library} 而不叫 {@code artifacts}</b>：{@code ops} 插件早已有
 * {@code GET /api/v1/public/artifacts/\{token\}}（挡板部署命令在用）。路由表**不查重、先注册先匹配**，
 * 同名会把 ops 那条**整体遮蔽**，正在跑的编排命令全部失效（S-166 首版实测踩到过，
 * 由 {@code ApiIntegrationExtraTests.opsArtifactFlows} 当场抓住）。故换名，两条并存、互不遮挡。
 * 现在制品搬进插件后这本可以不冲突了，但**改名只会平添风险，故一字不改**。</p>
 *
 * <p><b>字节仍只存一份</b>：{@code FileStore}（本地 / S3 可切换），本表只记「名字 + 分类 + 存储键 + 令牌」。
 * ops 的 {@code OpsArtifactHandler} 是**壳**（自己的路径 + 自己的命名空间），按 {@code artifact.*}
 * 读写同一张表——这正是「不重复实现」：下载与令牌只有一套。</p>
 *
 * @author aspinacher
 * @since 2026-11-01
 * @since 2026-11-06 退出内核，改做公共组件插件（S-166 回退）
 */
public class ArtifactHandler implements ApiHandler {

    /** 存储命名空间（同一后端里与其它模块隔开）。 */
    private static final String NAMESPACE = "artifacts";

    /**
     * 写权限点（上传 / 删除 / 分类维护）。
     *
     * <p>与 {@code plugin.json} 的 {@code permissions[]} / {@code roleGrants} **同码**——
     * 路由层用它拦一次，处理器里用它再拦一次（直调路径也要有门）。</p>
     */
    static final String MANAGE_PERMISSION = "artifact:manage:platform";

    /**
     * 单包上限。**故意留宽**：JDK 的 tar.gz 常见 150–200MB，JMeter 的 zip 约 90MB。
     *
     * <p>与 {@code PerfEngineHandler.MAX_BYTES} 同一量级——同一类东西，别一个能传一个不能。</p>
     */
    private static final long MAX_BYTES = 512L * 1024 * 1024;

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    /**
     * 把本插件的四条路由注册进路由表。
     *
     * <p><b>运行态不走这里</b>：插件路由由 {@code PluginRuntime} 按清单的 {@code api[]} 逐条注册
     * （同一处理器可挂多条路径，路径与权限都在清单里）。本方法给**单测**用——
     * 处理器层测试要真经过 {@code Router} 命中（首版 S-166 直调处理器、绕过路由，注册与下载分支
     * 因此漏了 17 行），但没有整套插件运行时，故按清单同一份路径在此重列一次。</p>
     *
     * <p>路径与 {@code plugin.json} 的 {@code api[]} <b>逐条一致</b>——不一致时测试会红。
     * 匿名口用 {@code addPublic}（不要求登录态），与运行态由清单 {@code "anonymous": true} 走的是同一条。</p>
     */
    void register(Router router) {
        router.add("GET", "/api/v1/artifacts", this);
        router.add("POST", "/api/v1/artifacts", this);
        router.add("GET", "/api/v1/artifacts/{id}", this);
        router.add("DELETE", "/api/v1/artifacts/{id}", this);
        router.add("GET", "/api/v1/artifacts/categories", this);
        router.add("GET", "/api/v1/artifacts/{id}/download", this);
        // S-318：清单 api[] 里还有这条（S-234 P6「谁在用」），此前漏列——register() 自称
        // 「路径与 api[] 逐条一致、不一致时测试会红」，却因无测试触达 usages 而一直不一致。
        router.add("GET", "/api/v1/artifacts/{id}/usages", this);
        router.addPublic("GET", "/api/v1/public/library/{token}", this);
    }

    @Override
    public Object handle(ScriptContext ctx) {
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if ("GET".equalsIgnoreCase(ctx.request.method) && path.endsWith("/download")) {
            return download(ctx);
        }
        if (path.startsWith("/api/v1/public/library")) {
            return serveAnonymous(ctx);
        }
        // **分类清单口**：前端据此渲染下拉，不再把类别写死在前端代码里
        // （写死的后果：管理员在配置里加了新类别，界面上**看不到它**，
        //   选不了、传不上去——「支持自定义类型」就落了个空）。
        if ("GET".equalsIgnoreCase(ctx.request.method) && path.endsWith("/categories")) {
            return ctx.ok(categories(ctx));
        }
        // **「谁在用这个制品」**（S-234 P6）：删除被拦时只说「有 N 个在用」不够——
        // 用户还得自己去别的页面一个个找 ⇒ 这里把**引用方的明细**直接给出来。
        if ("GET".equalsIgnoreCase(ctx.request.method) && path.endsWith("/usages")) {
            return usages(ctx);
        }
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase();
        return switch (method) {
            case "POST" -> upload(ctx);
            // **删除口**（S-231）：此前**页面上有「删除」按钮、后端却没有这条路由** ⇒ 点了必然 404。
            // 口径与 ops 那条 DELETE 一致：**软删**（保留行、令牌随之失效——byToken 带 is_deleted = 0）。
            case "DELETE" -> remove(ctx);
            default -> {
                // **单体读**（`GET /api/v1/artifacts/{id}`）：详情含匿名下载令牌（不含存储键）。
                // 挡板「部署」按实例绑定的制品 id 取令牌下发给目标机——原先在 ops 的壳里
                // （`GET /ops/artifacts/{id}`），S-226 合并制品后这条口**搬进制品库**。
                // 注意 `pathId()` 在无该路径参数时会抛 1001，故先用 `pathVar` 探一下。
                if (ctx.request.pathVar("id") != null) {
                    yield detail(ctx);
                }
                yield list(ctx);
            }
        };
    }

    /**
     * **「谁在用这个制品」**（S-234 P6）——`GET /api/v1/artifacts/{id}/usages`。
     *
     * <p><b>给界面用</b>：删除一个制品前，先看清「谁在用」——
     * 挡板实例 / 引擎包 / 动作各是哪些（id + 名字）。
     * 此前只有删除被拦时的一句「有 N 个在用」，**用户不知道该改哪个**。</p>
     */
    private Object usages(ScriptContext ctx) {
        Long id = ctx.pathId();
        if (ctx.db.one(ctx.sql("artifact.byId"), Arrays.asList(id)) == null) {
            return ctx.error(1004, "制品不存在");
        }
        return ctx.ok(ArtifactUsage.usages(ctx, id));
    }

    /**
     * **单体读**（`GET /api/v1/artifacts/{id}`）：制品详情（含匿名下载令牌，不含存储键）。
     *
     * <p>为什么要这条：挡板「部署」要按实例绑定的制品 id 取**匿名下载令牌**再下发给目标机
     * （`mock/frontend/src/mockOps.ts` 的 `deployInstance`）——目标机上没有平台 JWT，
     * **令牌本身就是授权**。</p>
     */
    private Object detail(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(ctx.sql("artifact.detail"), Arrays.asList(ctx.pathId()));
        if (row == null) {
            return ctx.error(1004, "制品不存在");
        }
        return ctx.ok(row);
    }

    /**
     * 删除（软删）。
     *
     * <p><b>为什么软删不物理删</b>：制品可能被**正在运行的编排**引用（挡板部署命令用它的令牌拉包），
     * 物理删会让那条编排在下次执行时拉到「文件不存在」，且**查不出原因**。
     * 软删保留行（历史可追）、令牌随之失效（{@code artifact.byToken} 带 {@code is_deleted = 0}），
     * 目标机下次拉包会拿到明确的 404 而不是「连到了某个别的东西」。</p>
     *
     * <p><b>软删之前先查引用（S-234 P0）</b>：软删会让令牌立刻失效 ⇒ 引用它的挡板
     * 下次部署就拉不到包，而**界面上的引用看起来完好无损**（仍显示「制品 #N」）——
     * 故障要等到真正部署时才暴露，现象与原因隔着好几层。故**被引用则拒绝删除**，
     * 并把「谁在用」明确说给用户（照 {@code deviceType.usedByNodes} 的既有口径：
     * 被引用的资源不许删，错误码 1005）。</p>
     */
    private Object remove(ScriptContext ctx) {
        requireManage(ctx);
        Long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("artifact.byId"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "制品不存在");
        }
        List<Map<String, Object>> usages = ArtifactUsage.usages(ctx, id);
        if (!usages.isEmpty()) {
            StringBuilder detail = new StringBuilder();
            for (Map<String, Object> usage : usages) {
                if (detail.length() > 0) {
                    detail.append("；");
                }
                detail.append(usage.get("source")).append(" ").append(usage.get("count")).append(" 个");
            }
            return ctx.error(1005, "该制品正在被使用，不能删除：" + detail
                    + "（先解除引用，或删掉那些引用它的对象）");
        }
        ctx.db.execute(ctx.sql("artifact.delete"), Arrays.asList(id));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("deleted", true);
        return ctx.ok(result);
    }

    /** 列表（不带存储键与令牌——那是内部信息，不必下发）。 */
    Object list(ScriptContext ctx) {
        String category = ctx.request.params.get("category");
        List<Map<String, Object>> rows = ctx.db.list(ctx.sql("artifact.list"), List.of());
        if (category != null && !category.isBlank()) {
            String want = category.trim().toUpperCase(Locale.ROOT);
            rows.removeIf(row -> !want.equals(String.valueOf(row.get("category"))));
        }
        return ctx.ok(rows);
    }

    /**
     * 上传（multipart：`file` + `category` / `name` / `version` / `description`）。
     *
     * <p><b>权限门（2026-11-08 改，S-231）</b>：此前是 {@code ctx.requireAdmin()}——
     * **只允许平台管理员**。而制品的日常使用者是**运维人员**（他们要传挡板包），
     * 管理员之外的运维角色**上传不了**。现改为**权限点判定** {@code artifact:manage:platform}
     * （路由层也声明了同一个码，见 {@code plugin.json}；ADMIN 天然拥有全部权限点）。
     *
     * <p><b>为什么不靠路由层就够</b>：路由层的权限码只挡「有没有这个权限点」，
     * 而本处理器的删除口是**新增**的、且单元测试是**直调处理器**（不经路由层），
     * 故处理器内也要自守一道——否则直调路径下写入完全无门。</p>
     */
    Object upload(ScriptContext ctx) {
        requireManage(ctx);
        MultiPartForm.UploadedFile uploaded = ctx.request.file("file");
        if (uploaded == null) {
            return ctx.error(1001, "请上传文件（表单字段名 file）");
        }
        byte[] content = uploaded.content;
        if (content == null || content.length == 0) {
            return ctx.error(1001, "文件内容为空");
        }
        if (content.length > MAX_BYTES) {
            return ctx.error(1001, "文件过大（上限 " + MAX_BYTES / 1024 / 1024 + "MB）");
        }
        String filename = UploadRoutes.safeName(uploaded.fileName);

        // **分类必须真实存在**（S-224）：不存在/未指定都明确报错，不静默归到别的分类——
        // 「看起来成功、其实放错地方」最难查（S-275 起无 OTHER 兜底，空分类同样报错）。
        String category = requestedCategory(ctx, ctx.request.field("category"));
        if (category == null) {
            String wanted = ctx.request.field("category");
            return ctx.error(1001, wanted == null || wanted.isBlank()
                    ? "请指定分类（到「制品库 › 管理分类」创建，或从下拉里选一个已存在的）"
                    : "分类不存在：" + wanted + "（到「制品库 › 管理分类」里添加，或从下拉里选一个已存在的）");
        }

        // **按分类校验扩展名**（S-224）：「压测引擎包」（zip/tar.gz）与「挡板 jar」（jar）
        // 的要求本就不同，此前**一律放行**。白名单存在分类元数据里（extensions 列）；
        // 没配 = 不限（向后兼容：老分类没这个约束）。
        String extensionError = checkExtension(ctx, category, filename);
        if (extensionError != null) {
            return ctx.error(1001, extensionError);
        }

        String name = nonBlank(ctx.request.field("name"), filename);
        String version = nonBlank(ctx.request.field("version"), null);
        String description = nonBlank(ctx.request.field("description"), null);

        // 同名同版本只留一条：重复上传即冲突，不悄悄堆两份（SQL 见 artifact.existsLike）
        Map<String, Object> dup = ctx.db.one(ctx.sql("artifact.existsLike"),
                Arrays.asList(category, name, version, version));
        if (dup != null) {
            return ctx.error(1005, "该分类下已有同名同版本制品：" + category + " / " + name
                    + (version == null ? "" : " / " + version));
        }

        String token = newToken(32);
        String stored = ctx.files.save(NAMESPACE + "/" + category.toLowerCase(Locale.ROOT), filename, content);
        long id = ctx.db.insert(ctx.sql("artifact.insert"), Arrays.asList(
                category, name, version, filename, stored, (long) content.length,
                mimeOf(filename), sha256(content), description,
                ctx.user == null ? null : ctx.user.get("username"), token, ctx.now()));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("category", category);
        result.put("name", name);
        result.put("version", version);
        result.put("sizeBytes", content.length);
        result.put("sha256", sha256(content));
        result.put("downloadToken", token);
        result.put("downloadUrl", "/api/v1/public/artifacts/" + token);
        return ctx.ok(result);
    }

    /** 登录态下载（给前端）。 */
    private Object download(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(ctx.sql("artifact.byId"),
                Arrays.asList(ctx.pathId()));
        if (row == null) {
            return ctx.error(1004, "制品不存在");
        }
        return bytesOf(ctx, row);
    }

    /**
     * 匿名下载（给目标机上的编排命令）。
     *
     * <p>公开：{@code PerfEnginePackTests} 跨包直调（验「令牌即授权」的边界：形状非法 1001 /
     * 查不到 1004 / 取不到字节也 1004）。运行态经 {@code handle} 进来，本方法就是它的一个分支。</p>
     */
    public Object serveAnonymous(ScriptContext ctx) {
        String token = ctx.request.pathVar("token");
        if (token == null || !token.matches("[0-9a-f]{32}")) {
            return ctx.error(1001, "令牌非法");
        }
        Map<String, Object> row = ctx.db.one(ctx.sql("artifact.byToken"), Arrays.asList(token));
        if (row == null) {
            return ctx.error(1004, "制品不存在或令牌已失效");
        }
        return bytesOf(ctx, row);
    }

    /** 按行取字节、原样回（**不套 JSON 信封**——二进制经 Base64 转一圈既绕又易踩字符集坑）。 */
    private Object bytesOf(ScriptContext ctx, Map<String, Object> row) {
        byte[] bytes;
        try {
            bytes = ctx.files.read(String.valueOf(row.get("storeKey")));
        } catch (Exception ex) {
            // 取不到字节＝该制品已丢失，是「没有」不是「服务坏了」——回 1004，与 UploadRoutes 同形同码
            return ctx.error(1004, "文件不可读：" + ex.getMessage());
        }
        if (bytes == null) {
            return ctx.error(1004, "制品内容缺失");
        }
        String mime = row.get("mime") == null ? "application/octet-stream" : String.valueOf(row.get("mime"));
        return new RawBytes(200, mime, bytes);
    }

    // ---------- 内部 ----------

    /**
     * 写操作的门：**要有 {@code artifact:manage:platform} 权限点**（S-231）。
     *
     * <p>权限点由角色模板授予（{@code plugin.json} 的 {@code roleGrants}）：
     * MAINTAINER / CONTRIBUTOR 有，VIEWER 没有（只读）。ADMIN 天然拥有全部权限点
     * （见 {@code Authenticator.hasAuthority}）。</p>
     *
     * <p><b>为什么处理器里还要再守一道</b>：路由层已经声明了同一个权限码，
     * 但**单元测试直调处理器**（不经路由层），处理器不自守就等于那条路径无门。</p>
     */
    private void requireManage(ScriptContext ctx) {
        if (!Authenticator.hasAuthority(ctx.user, MANAGE_PERMISSION)) {
            throw ApiException.forbidden("缺少权限点：" + MANAGE_PERMISSION);
        }
    }

    /**
     * 合法分类清单：真源是表 {@code artifact_category}（S-224）；S-275 起**无任何内置预置**——
     * 表空即空清单，用户在「管理分类」里自建。上传侧对空目录保持「不限」的既有
     * 兼容语义（老库无目录时不拦上传）；目录非空则清单外的分类明确报错。
     */
    private List<String> categories(ScriptContext ctx) {
        return categoryCodes(ctx);
    }

    /**
     * 取上传时指定的分类（**必须是真实存在的分类**）。
     *
     * <p>空 → {@code null}（由调用方报「请指定分类」——S-275 起无 OTHER 兜底）；
     * 指定了但不存在 → 同样回 {@code null}（由调用方报明确错误）。</p>
     *
     * <p><b>为什么不再静默归 OTHER</b>（S-224）：此前不存在的分类被**静默归到 OTHER**——
     * 用户以为自己放进了「挡板包」，实际落在了「其它」里，**界面上看不出来**
     * （分类列只显示 OTHER，要看数据才知道）。这种「看起来成功、其实放错地方」最难查。</p>
     */
    private String requestedCategory(ScriptContext ctx, String raw) {
        String value = raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
        if (value.isEmpty()) {
            return null;
        }
        List<String> allowed = categories(ctx);
        if (allowed.isEmpty() || allowed.contains(value)) {
            return value;
        }
        return null;
    }

    /**
     * 按分类的扩展名白名单校验（**没配 = 不限**）。
     *
     * @return 合规则返回 null；不合规则返回给用户看的错误文字
     */
    private String checkExtension(ScriptContext ctx, String category, String filename) {
        if (category == null) {
            return null;
        }
        String allowed;
        try {
            Map<String, Object> row = ctx.db.one(ctx.sql("artifact.category.extensions"),
                    Arrays.asList(category));
            allowed = row == null || row.get("extensions") == null
                    ? null : String.valueOf(row.get("extensions")).trim();
        } catch (RuntimeException ignored) {
            // 表不存在（老库 / 测试库）→ 不校验
            return null;
        }
        if (allowed == null || allowed.isEmpty()) {
            return null;
        }
        String lower = filename.toLowerCase(Locale.ROOT);
        for (String item : allowed.split(",")) {
            String ext = item.trim().toLowerCase(Locale.ROOT);
            if (ext.isEmpty()) {
                continue;
            }
            if (!ext.startsWith(".")) {
                ext = "." + ext;
            }
            if (lower.endsWith(ext)) {
                return null;
            }
        }
        return "分类「" + category + "」只接受这些扩展名：" + allowed + "；当前：" + filename;
    }

    /**
     * 从表 {@code artifact_category} 读分类 code 清单（取不到表 / 表为空 → 空列表）。
     *
     * <p><b>为什么要容错</b>：表是插件自己的，可它可能被重建过（重构期「库重建」口径），
     * 或测试库里根本没建。取不到就回落配置键，<b>不能整个功能挂掉</b>。</p>
     */
    private List<String> categoryCodes(ScriptContext ctx) {
        List<String> out = new ArrayList<>();
        try {
            for (Map<String, Object> row : ctx.db.list(ctx.sql("artifact.category.codes"), List.of())) {
                Object code = row.get("code");
                if (code != null && !String.valueOf(code).isBlank()) {
                    out.add(String.valueOf(code).trim().toUpperCase(Locale.ROOT));
                }
            }
        } catch (RuntimeException ignored) {
            // 表不存在（老库 / 测试库）→ 用配置兜底
            return List.of();
        }
        return out;
    }

    private static String nonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    /**
     * 按扩展名猜 MIME（与 {@code UploadRoutes.contentTypeOf} 同源思路，这里只关心下载类型）。
     *
     * <p><b>文本类型要认</b>（S-226 随合并补齐）：此前只认压缩包与 jar，
     * {@code .txt / .log / .md / .json / .csv} 一律回落 {@code application/octet-stream}
     * ——浏览器拿到「二进制流」会把文本制品当文件下载、预览也认不出类型。
     * 旧 ops 壳认这些类型，合并后**不能把能力弄丢**。</p>
     */
    static String mimeOf(String filename) {
        String name = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (name.endsWith(".zip")) {
            return "application/zip";
        }
        if (name.endsWith(".tar.gz") || name.endsWith(".tgz") || name.endsWith(".gz")) {
            return "application/gzip";
        }
        if (name.endsWith(".jar")) {
            return "application/java-archive";
        }
        if (name.endsWith(".txt") || name.endsWith(".log") || name.endsWith(".md")) {
            return "text/plain";
        }
        if (name.endsWith(".json")) {
            return "application/json";
        }
        if (name.endsWith(".csv")) {
            return "text/csv";
        }
        if (name.endsWith(".xml")) {
            return "application/xml";
        }
        if (name.endsWith(".html") || name.endsWith(".htm")) {
            return "text/html";
        }
        if (name.endsWith(".yaml") || name.endsWith(".yml")) {
            return "application/yaml";
        }
        if (name.endsWith(".sh")) {
            return "application/x-sh";
        }
        if (name.endsWith(".py")) {
            return "text/x-python";
        }
        if (name.endsWith(".groovy")) {
            return "text/x-groovy";
        }
        return "application/octet-stream";
    }

    static String sha256(byte[] bytes) {
        try {
            StringBuilder hex = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (Exception error) {
            return null;
        }
    }

    /** `n` 个十六进制字符的随机 token（不可猜即可，够长）。 */
    private static String newToken(int n) {
        char[] chars = new char[n];
        for (int i = 0; i < n; i++) {
            chars[i] = HEX[RANDOM.nextInt(HEX.length)];
        }
        return new String(chars);
    }
}
