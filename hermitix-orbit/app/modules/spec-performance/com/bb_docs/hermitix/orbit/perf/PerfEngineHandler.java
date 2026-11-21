package com.bb_docs.hermitix.orbit.perf;

import com.bb_docs.hermitix.orbit.script.ScriptContext;
import com.bb_docs.hermitix.orbit.spi.ApiHandler;
import com.bb_docs.hermitix.orbit.spi.RawBytes;
import com.bb_docs.hermitix.orbit.web.MultiPartForm;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import tools.jackson.databind.ObjectMapper;

/**
 * **执行引擎安装包**（`GET/POST /api/v1/perf-engines`、`DELETE .../{id}`、`GET .../{id}/download`）。
 *
 * <p>解决的问题：JMeter / JDK 原先只能靠执行机上**预放好的目录**（`AGENT_JMETER_BASE_DIR` 下的
 * 一级子目录），平台侧只能维护一串**目录名**（`perf.engine.jmeter.versions`）。想用别的版本就得
 * 登录每台执行机手工解包。这里让管理员把**官方发布的 zip / tar.gz** 直接传上平台。</p>
 *
 * <p><b>版本名不用人填</b>：从包内**顶级目录名**识别（`apache-jmeter-5.6.3.zip` → `apache-jmeter-5.6.3`；
 * `openjdk-17.0.2_linux-x64_bin.tar.gz` → `jdk-17.0.2`），因为执行机就是按**目录名**找 home 的
 * （见 {@code AgentConfig} 的「版本 = 安装目录下的一级子目录名」）。人填的版本名跟目录名对不上，
 * 执行时才会炸——不如从包里读出来。</p>
 *
 * <p><b>识别规则可配置</b>（39 册 §四，件③）：引擎的 {@code pack_detect} JSON 声明接受的压缩包形态
 * （archive）与版本抽取正则（versionRegex）；未配置＝通用识别（顶级目录名），行为不变。</p>
 *
 * <p><b>平台级</b>（路径不带项目前缀）：JMeter / JDK 是**执行机的基础设施**，跟项目无关，
 * 与 `global-pools` 同理——项目里选哪个版本是引用，版本本身不按项目存。</p>
 *
 * <p>权限：读 `engine:view`、写 `engine:manage:platform`（与 `pool:manage:platform` 一个路子）。</p>
 *
 * <p><b>别和 `spec-performance.engine.*` 搞混</b>：那一组读写的是**场景级**表 `perf_scenario_engine`
 * （某个场景选用哪个 JMeter/JDK 版本）；这里管的是**平台上可用的安装包**（表 `engine_pack`，S-306 起域无关）。
 * 两条命名只差一个 `Pack`，但一个按场景存、一个是平台级——本类初版就撞过这个坑
 * （复用了 `engine.*` 前缀，SQL 目录直接报 key 重复）。S-306 起**域无关**：清单/上传/删除都带
 * domain 维度（缺省 PERF），通用路由 `/api/v1/engine-packs` 与旧路由 `/api/v1/perf-engines*` 等价。
     */
public class PerfEngineHandler implements ApiHandler {

    /**
     * jmeter 引擎的 code（**小写**，与 {@code engine_registry.code} 一致）。
     *
     * <p><b>为什么是小写</b>：S-222 起引擎 code 是 {@code engine_registry} 表的稳定键
     * （{@code jmeter} / {@code k6} / …），与 {@code perf.engines} 配置里的写法一致
     * （此前是 {@code jmeter|JMeter|jmx|...}，id 本来就是小写）。</p>
     */
    static final String KIND_JMETER = "jmeter";

    /** 接受的官方发布包形态（JMeter 发 .zip，OpenJDK/Oracle JDK 发 .tar.gz）。 */
    private static final List<String> ARCHIVE_EXTENSIONS = List.of(".zip", ".tar.gz", ".tgz");

    /** 上传路径依赖**制品库插件**的这两条 key（写入 + 回读取令牌与存储键）。 */
    private static final List<String> ARTIFACT_REQUIRED_KEYS = List.of("artifact.insert", "artifact.byId");

    /** pack_detect 等 JSON 列的解析器（tools.jackson，与各插件同款）。 */
    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * 单包上限。**故意留宽**：JDK 的 tar.gz 常见 150–200MB。
     *
     * <p>注意这条路是「整包读进内存」的——与既有的场景文件上传/下发同一套代价。
     * 真按「上万用户」压的话，下一步该换成**预签名直连**（{@code FileStore.presignGet}，
     * 平台不中转字节）；本地磁盘存储没有直连端点，故先保底走平台。</p>
     */
    private static final long MAX_BYTES = 512L * 1024 * 1024;

    @Override
    public Object handle(ScriptContext ctx) {
        String method = ctx.request.method == null ? "GET" : ctx.request.method.toUpperCase(Locale.ROOT);
        String path = ctx.request.path == null ? "" : ctx.request.path;
        if ("GET".equals(method) && path.contains("/public/engine-packs/")) {
            return downloadByToken(ctx);
        }
        if ("GET".equals(method) && path.endsWith("/download")) {
            return download(ctx);
        }
        if ("GET".equals(method)) {
            return list(ctx);
        }
        if ("DELETE".equals(method)) {
            return remove(ctx);
        }
        return upload(ctx);
    }

    /** 已登记的安装包（不带存储键——那是内部信息，不必下发）。 */
    private Object list(ScriptContext ctx) {
        // 39 册 §三：包清单按域过滤（?domain=PERF）；缺省＝全域（兼容旧调用与冒烟脚本）
        String domain = ctx.request.param("domain");
        return ctx.ok(ctx.db.list(ctx.sql("spec-performance.engine.pack.list"),
                Arrays.asList(domain, domain)));
    }

    /** 上传（multipart：`file` + `engineCode` + `domain`，后两个缺省兼容旧 kind 字段）。版本名从包里读，不让人填。 */
    private Object upload(ScriptContext ctx) {
        // 制品库插件没启用 → 上传直接报错（**只挡这一条路径**：列表 / 下载 / 删除读的是本域
        // `engine_pack` 表（S-306 前为 perf_engine_pack），与制品库无关，不该跟着一起失效。见 S-209）
        //
        // 查的是**本路径真正要用到的那两条 key**（写入 + 回读）：判据与用键必须一致，
        // 否则会掉进 `SqlCatalog.sql` 的 fail fast（500 内部错），而我们要的是明确错误（1008）。
        for (String key : ARTIFACT_REQUIRED_KEYS) {
            if (!com.bb_docs.hermitix.orbit.data.SqlCatalog.keys().contains(key)) {
                return ctx.error(1008, "制品库插件未启用，无法上传安装包（请在插件管理里启用「制品库」）");
            }
        }
        MultiPartForm.UploadedFile uploaded = ctx.request.file("file");
        if (uploaded == null) {
            return ctx.error(1001, "请上传安装包（表单字段名 file）");
        }
        byte[] content = uploaded.content;
        if (content == null || content.length == 0) {
            return ctx.error(1001, "安装包内容为空");
        }
        if (content.length > MAX_BYTES) {
            return ctx.error(1001, "安装包过大（上限 " + MAX_BYTES / 1024 / 1024 + "MB）");
        }

        // **所属引擎**（S-222）：此前是写死的 `kind`（只有 JMETER / JDK 两值），
        // 现在是**引擎清单里的 code**——「这个包属于哪个引擎」是关联关系的载体。
        //
        // **为什么不再限定两个值**：JMeter 与 JDK 不是两个**引擎**——JMeter 是引擎、
        // JDK 是它的运行时依赖。但 JDK **确实是个可安装包**，故保留 jdk 作为一个 code，
        // 只是它的能力集为空（不作为「跑脚本的引擎」出现在脚本引擎下拉里）。
        String engineField = ctx.request.field("engineCode");
        if (engineField == null || engineField.isBlank()) {
            engineField = ctx.request.field("kind");
        }
        String engineCode = engineField == null ? "" : engineField.trim().toLowerCase(Locale.ROOT);
        if (engineCode.isEmpty()) {
            return ctx.error(1001, "请选择这个包属于哪个引擎（engineCode）");
        }
        // 域维度（39 册 §二）：包随其引擎走；缺省 PERF（引擎管理页域选择器的默认域）
        String domainField = ctx.request.field("domain");
        String domain = domainField == null || domainField.isBlank() ? "PERF" : domainField.trim();
        if (!engineExists(ctx, domain, engineCode)) {
            return ctx.error(1001, "引擎不存在：" + engineCode + "（先到「引擎管理」里添加该引擎）");
        }

        String filename = uploaded.fileName == null || uploaded.fileName.isBlank()
                ? "engine" + suffixOf(engineCode) : uploaded.fileName.trim();
        // 件③（39 册 §四）：识别规则从 engine_registry.pack_detect 读；规则缺失（未配置 / 老库 /
        // 测试库）→ 通用识别（archive 全集 + 顶级目录名），行为与既往一致。
        Map<String, Object> engine = engineOf(ctx, domain, engineCode);
        PackRule rule = PackRule.of(engine == null ? null : engine.get("packDetect"));
        List<String> accepted = rule == null ? ARCHIVE_EXTENSIONS : rule.acceptedExtensions();
        String lower = filename.toLowerCase(Locale.ROOT);
        if (accepted.stream().noneMatch(lower::endsWith)) {
            return ctx.error(1001, "只接受官方发布包（" + String.join(" / ", accepted) + "），当前：" + filename
                    + (rule == null ? "" : "（识别规则来自引擎「" + engineCode + "」的 pack_detect）"));
        }

        String version = detectVersion(filename, content, rule);
        if (version == null || version.isBlank()) {
            // 识别失败带「包内顶级条目清单」（39 册 §七.2 裁决）：用户能对着清单核对包形
            return ctx.error(1001, "没能从包里认出安装目录名——请确认是官方发布的原始压缩包（包内应有一个顶级目录，"
                    + "如 apache-jmeter-5.6.3/ 或 jdk-17.0.2/）。包内顶级条目：" + topEntriesOf(filename, content)
                    + (rule != null && rule.versionRegex != null ? "；识别规则 versionRegex=" + rule.versionRegex.pattern() : ""));
        }
        if (exists(ctx, domain, engineCode, version)) {
            return ctx.error(1005, "该版本已上传：" + engineCode + " / " + version);
        }

        // **字节与令牌归制品库插件**（2026-11-06 退出内核，改做公共组件插件）：这里只留「引擎语义」
        // ——engineCode / version。以前 perf 自己存一份字节、自己发令牌、自己一个匿名端点，同一件事两处描述；
        // 且制品本就是跨域共用对象（ops 下发要它、挡板部署也要它），故一律按 `artifact.*` 引用它。
        //
        // **两条 insert 必须同事务**：先写制品那行、再写本域那行。若无事务，本域 insert 失败
        // （比如唯一键撞了）时制品那行已提交 → 制品库里多一条没人引用的孤儿（实测踩到过）。
        long[] packBox = {0};
        long[] box = {0};
        String[] tokenBox = {null};
        ctx.db.tx(() -> {
            Map<String, Object> artifact = uploadArtifact(ctx, engineCategory(ctx), filename, content);
            box[0] = ((Number) artifact.get("id")).longValue();
            tokenBox[0] = String.valueOf(artifact.get("downloadToken"));
            packBox[0] = ctx.db.insert(ctx.sql("spec-performance.engine.pack.insert"), Arrays.asList(
                    domain, engineCode, version, filename, box[0], String.valueOf(artifact.get("storeKey")),
                    (long) content.length, sha256(content),
                    "", "",   // os / arch（39 册 §十一：空 = 通用包；claim 按节点平台匹配随件⑤）
                    ctx.user == null ? null : ctx.user.get("username"), tokenBox[0], ctx.now(), ctx.now()));
            return null;
        });
        long artifactId = box[0];
        String token = tokenBox[0];

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", packBox[0]);
        result.put("engineCode", engineCode);
        result.put("version", version);
        result.put("filename", filename);
        result.put("sizeBytes", content.length);
        result.put("artifactId", artifactId);
        result.put("downloadToken", token);
        return ctx.ok(result);
    }

    /**
     * 引擎安装包在**制品库**里归哪个分类。
     *
     * <p>**为什么查目录而不写死 {@code "ENGINE"}**（S-224）：分类已经**数据化**了
     * （可增删改、可排序），把某个 code 写死在代码里就是**第二处真源**——
     * 管理员改了分类的 id / 名字，引擎包就会落进一个不存在的分类。</p>
     *
     * <p>取不到目录（制品库插件没建表 / 老库）时回落 {@code ENGINE}——
     * 那是最可能的归类，且 {@code artifact.insert} 不校验分类（校验在
     * {@code ArtifactHandler.upload} 那边，那是另一条路）。</p>
     */
    private static String engineCategory(ScriptContext ctx) {
        try {
            List<Map<String, Object>> rows = ctx.db.list(
                    ctx.sql("artifact.category.codes"), List.of());
            for (Map<String, Object> row : rows) {
                Object code = row.get("code");
                if (code != null && "ENGINE".equalsIgnoreCase(String.valueOf(code))) {
                    return String.valueOf(code);
                }
            }
        } catch (RuntimeException ignored) {
            // 制品库目录读不到 → 回落
        }
        return "ENGINE";
    }

    /** 引擎是否存在（表 {@code engine_registry}，按域查）。取不到表时回落配置清单（别把上传功能整个堵死）。 */
    private static boolean engineExists(ScriptContext ctx, String domain, String engineCode) {
        try {
            if (ctx.db.one(ctx.sql("spec-performance.engine.registry.existsCode"),
                    Arrays.asList(domain, engineCode)) != null) {
                return true;
            }
        } catch (RuntimeException ignored) {
            // 表不存在 → 回落配置清单
        }
        if (!"PERF".equals(domain)) {
            // 配置清单（perf.engines 种子）是性能域的回落——非 PERF 域没有配置可回落
            return false;
        }
        for (Map<String, Object> engine : PerfSupport.engines(ctx)) {
            if (engineCode.equals(String.valueOf(engine.get("id")))) {
                return true;
            }
        }
        return false;
    }

    /**
     * 把字节投进**制品库插件**（`artifact.*` SQL key），回 `{id, storeKey, downloadToken, sha256}`。
     *
     * <p>**插件按 key 引用另一插件的目录**：目录是一处定义、只读不写对方的状态——不自己另存一份字节、
     * 不自己发令牌。制品库不在时**只有上传这条路报错**（本域的列表 / 下载 / 删除读自己的表，照常）——
     * 早先用清单的 {@code requires: ["artifact"]} 声明依赖，粒度太粗：依赖不满足会让整个本域
     * 不生效，连项目看板上的性能段都整段消失（S-209）。</p>
     */
    private static Map<String, Object> uploadArtifact(ScriptContext ctx, String category,
                                                      String filename, byte[] content) {
        long id = ctx.db.insert(ctx.sql("artifact.insert"), java.util.Arrays.asList(
                category,
                filename,
                null,                       // version：由调用方按域语义另记（这里是引擎版本）
                filename,
                ctx.files.save("perf/engines/" + category.toLowerCase(Locale.ROOT), filename, content),
                (long) content.length,
                contentTypeOf(filename),
                sha256(content),
                null,                       // description
                ctx.user == null ? null : ctx.user.get("username"),
                downloadToken(),
                ctx.now()));
        Map<String, Object> row = ctx.db.one(ctx.sql("artifact.byId"), List.of(id));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", id);
        out.put("storeKey", row.get("storeKey"));
        out.put("downloadToken", row.get("downloadToken"));
        out.put("sha256", row.get("sha256"));
        return out;
    }

    /**
     * 删除登记（**不再物理删字节**——S-234 P0）。
     *
     * <p><b>为什么不删字节</b>：字节的**所有者是制品库**（{@code engine_pack.artifact_id}
     * 指向 {@code artifact.id}，字节存在制品库那份的存储键下）。此前这里 {@code ctx.files.delete}
     * 把字节删了、**制品行却还活着** ⇒ 制品库里「这个包在」，下载口却回「文件不可读」——
     * <b>同一个包两处说法相反</b>。且这段删的是**制品库那条记录指向的字节**：
     * 那个包若同时被别的消费方引用，字节一删，别的消费方一起坏。
     * ⇒ 字节的生死归制品库（删制品时统一处理），本域只删自己的**登记行**。</p>
     *
     * <p><b>删之前查引用</b>：这个包被场景选用了（{@code perf_scenario_engine} 的两个包列）
     * ⇒ 拒绝删除。删了的话场景的 {@code *_pack_id} 变成悬空 id：运行期不炸（版本名是物化值），
     * 但「高级配置页里那个包选项消失了」，再保存场景时无法回填——**故障延后到保存时才暴露**。</p>
     */
    private Object remove(ScriptContext ctx) {
        long id = ctx.pathId();
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.engine.pack.get"), Arrays.asList(id));
        if (row == null) {
            return ctx.error(1004, "安装包不存在");
        }
        long sceneCount = countScenes(ctx, id);
        if (sceneCount > 0) {
            return ctx.error(1005, "该安装包正被 " + sceneCount + " 个场景选用，不能删除"
                    + "（先在场景的「引擎版本」里换掉它）");
        }
        ctx.db.execute(ctx.sql("spec-performance.engine.pack.delete"), Arrays.asList(id));
        return ctx.ok(Map.of("deleted", true));
    }

    /** 这个包被多少个场景选用（两个包列都算——一个包可能既当引擎包又当 JDK 包）。 */
    private static long countScenes(ScriptContext ctx, long packId) {
        Map<String, Object> row = ctx.db.one(
                ctx.sql("spec-performance.engine.pack.countScenes"), Arrays.asList(packId, packId));
        return row == null || !(row.get("c") instanceof Number number) ? 0L : number.longValue();
    }

    /**
     * 下载原始包（**执行机**拉去解包用）。
     *
     * <p>返回 {@link RawBytes}——内核按字节原样写回、不套 JSON 信封（套了的话二进制会被 UTF-8 转坏）。</p>
     */
    /** anonymous download by pack token (target machine curls without login). */
    private Object downloadByToken(ScriptContext ctx) {
        String token = ctx.request.pathVar("token");
        System.out.println("PROBE downloadByToken token=" + token + " path=" + ctx.request.path);
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.engine.pack.byToken"),
                List.of(token == null ? "" : token));
        if (row == null) {
            return ctx.error(1004, "pack not found (invalid token)");
        }
        byte[] bytes = ctx.files.read(String.valueOf(row.get("storeKey")));
        return new RawBytes(200, contentTypeOf(String.valueOf(row.get("filename"))), bytes);
    }

    private Object download(ScriptContext ctx) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.engine.pack.get"), Arrays.asList(ctx.pathId()));
        if (row == null) {
            return ctx.error(1004, "安装包不存在");
        }
        byte[] bytes = ctx.files.read(String.valueOf(row.get("storeKey")));
        return new RawBytes(200, contentTypeOf(String.valueOf(row.get("filename"))), bytes);
    }

    // ---------- 内部 ----------

    private static boolean exists(ScriptContext ctx, String domain, String engineCode, String version) {
        Map<String, Object> row = ctx.db.one(ctx.sql("spec-performance.engine.pack.existsPack"),
                Arrays.asList(domain, engineCode, version));
        return row != null && ((Number) row.get("c")).intValue() > 0;
    }

    /**
     * 生成 32 位十六进制匿名下载令牌——与 {@code OpsArtifactHandler.downloadToken} 同形同算法。
     *
     * <p>**各插件一份**不是重复：插件之间不共用 SQL 目录、也不互调私有方法（ops 一禁用，
     * perf 的上传就得跟着炸）。同算法保证令牌形态一致（公开端点按 {@code [0-9a-f]{32}} 校验）。</p>
     */
    static String downloadToken() {
        byte[] bytes = new byte[16];
        new java.security.SecureRandom().nextBytes(bytes);
        StringBuilder out = new StringBuilder(32);
        for (byte b : bytes) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }

    /**
     * 未给文件名时的兜底后缀。
     *
     * <p><b>按引擎分</b>（S-222）：jmeter 发 .zip（JDK 发 .tar.gz）。
     * 认不出的引擎按 .tar.gz 兜（多数非 Java 引擎是 tar 包）。</p>
     */
    private static String suffixOf(String engineCode) {
        return KIND_JMETER.equals(engineCode) ? ".zip" : ".tar.gz";
    }

    /**
     * 包识别规则（39 册 §四 pack_detect JSON）：
     * {@code {"archive":"zip|tar.gz","versionFrom":"topdir","versionRegex":"(?i)…"}}。
     *
     * <p><b>解析失败 / 规则不完整视同未配置</b>（回落通用识别）——一个坏 JSON 不能把上传整个堵死；
     * versionFrom 只认 {@code topdir}（39 册 §七.2 裁决：路径+正则够用先做，不上脚本引擎）。</p>
     */
    private static final class PackRule {
        /** 接受的压缩包扩展名（带点；zip 一族 / tar.gz 一族归一）。 */
        final List<String> accepted;
        /** 可选：对顶级目录名抽语义版本（捕获组 1 优先，无组取全匹配）；不匹配 = 识别失败。 */
        final java.util.regex.Pattern versionRegex;

        private PackRule(List<String> accepted, java.util.regex.Pattern versionRegex) {
            this.accepted = accepted;
            this.versionRegex = versionRegex;
        }

        /** 解析 pack_detect；空 / 坏 JSON / 坏正则 / versionFrom 不是 topdir → null（视同未配置）。 */
        static PackRule of(Object raw) {
            String json = raw == null ? null : String.valueOf(raw).trim();
            if (json == null || json.isBlank()) {
                return null;
            }
            try {
                Map<String, Object> map = JSON.readValue(json, Map.class);
                Object from = map.get("versionFrom");
                if (from != null && !"topdir".equalsIgnoreCase(String.valueOf(from).trim())) {
                    return null;   // 只认 topdir；其它取法不猜（39 册 §七.2）
                }
                List<String> accepted = new ArrayList<>();
                Object archive = map.get("archive");
                if (archive instanceof String text && !text.isBlank()) {
                    for (String token : text.split("\\|")) {
                        for (String ext : extensionsOf(token)) {
                            if (!accepted.contains(ext)) {
                                accepted.add(ext);
                            }
                        }
                    }
                }
                Object regex = map.get("versionRegex");
                java.util.regex.Pattern pattern = null;
                if (regex instanceof String text && !text.isBlank()) {
                    pattern = java.util.regex.Pattern.compile(text.trim());   // 坏正则 → 视同未配置
                }
                return new PackRule(accepted, pattern);
            } catch (Exception ignored) {
                return null;
            }
        }

        /** 记号 → 扩展名（zip 一族 / tar.gz 一族；tar.gz 与 tgz 同族同接受，与通用全集一致）。 */
        private static List<String> extensionsOf(String token) {
            String t = token == null ? "" : token.trim().toLowerCase(Locale.ROOT);
            if (t.equals("zip") || t.equals(".zip")) {
                return List.of(".zip");
            }
            if (t.equals("tar.gz") || t.equals(".tar.gz") || t.equals("tgz") || t.equals(".tgz")) {
                return List.of(".tar.gz", ".tgz");
            }
            return List.of();
        }

        /** 接受的扩展名（规则没写 archive → 通用全集，行为与既往一致）。 */
        List<String> acceptedExtensions() {
            return accepted.isEmpty() ? ARCHIVE_EXTENSIONS : accepted;
        }
    }

    /** 按（域, code）取引擎行（读 pack_detect 用；表不在 / 查不到回 null，与 engineExists 容错同口径）。 */
    private static Map<String, Object> engineOf(ScriptContext ctx, String domain, String engineCode) {
        try {
            return ctx.db.one(ctx.sql("spec-performance.engine.registry.byCode"),
                    Arrays.asList(domain, engineCode));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /** 规则的 versionRegex 后处理：匹配取捕获组 1（无组取全匹配）；不匹配 = 识别失败（null）。 */
    private static String applyVersionRegex(PackRule rule, String top) {
        if (rule == null || rule.versionRegex == null) {
            return top;
        }
        java.util.regex.Matcher matcher = rule.versionRegex.matcher(top);
        if (!matcher.find()) {
            return null;
        }
        return matcher.groupCount() > 0 ? matcher.group(1) : matcher.group();
    }

    /**
     * 包内**顶级条目清单**（识别失败时的排障信息，39 册 §七.2 裁决）。
     *
     * <p>zip 遍历条目取首段；tar.gz 沿 512 字节头走流（按条目 size 跳数据块）。只取前 8 个去重值、
     * 最多扫 64 个条目——这是**给人看的排障清单**，不是解压。读不出（损坏 / 不是压缩包）如实说明。</p>
     */
    static String topEntriesOf(String filename, byte[] content) {
        boolean zip = filename.toLowerCase(Locale.ROOT).endsWith(".zip");
        List<String> tops = new ArrayList<>();
        try {
            if (zip) {
                try (ZipInputStream zipStream = new ZipInputStream(new ByteArrayInputStream(content))) {
                    ZipEntry entry;
                    while (tops.size() < 8 && (entry = zipStream.getNextEntry()) != null) {
                        String name = entry.getName();
                        if (name == null || name.isBlank() || name.startsWith("__MACOSX")) {
                            continue;
                        }
                        String top = topLevel(name);
                        if (!tops.contains(top)) {
                            tops.add(top);
                        }
                    }
                }
            } else {
                try (InputStream gz = new GZIPInputStream(new ByteArrayInputStream(content))) {
                    byte[] header = new byte[512];
                    int scanned = 0;
                    while (tops.size() < 8 && scanned++ < 64) {
                        if (gz.readNBytes(header, 0, header.length) < 512) {
                            break;
                        }
                        boolean allZero = true;
                        for (byte b : header) {
                            if (b != 0) {
                                allZero = false;
                                break;
                            }
                        }
                        if (allZero) {
                            break;   // tar 终止块
                        }
                        int end = 0;
                        while (end < 100 && header[end] != 0) {
                            end++;
                        }
                        String name = new String(header, 0, end, StandardCharsets.UTF_8).trim();
                        if (!name.isBlank() && !tops.contains(topLevel(name))) {
                            tops.add(topLevel(name));
                        }
                        long skip = ((tarEntrySize(header) + 511) / 512) * 512;
                        while (skip > 0) {
                            long n = gz.skip(skip);
                            if (n <= 0) {
                                break;
                            }
                            skip -= n;
                        }
                    }
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 清单只是辅助信息：读不出就如实说
        }
        return tops.isEmpty() ? "（读不出，可能不是压缩包或包已损坏）" : String.join("、", tops);
    }

    /** tar 头偏移 124 的 12 字节八进制 size（跳数据块用；非八进制回 0——只影响清单完整度）。 */
    private static long tarEntrySize(byte[] header) {
        long size = 0;
        for (int i = 124; i < 136; i++) {
            byte b = header[i];
            if (b == 0 || b == ' ') {
                break;
            }
            if (b < '0' || b > '7') {
                return 0;
            }
            size = size * 8 + (b - '0');
        }
        return size;
    }
    /**
     * 从包内**顶级目录名**识别版本。
     *
     * <p>zip 读第一个条目；tar.gz 读第一块 512 字节的 tar 头（文件名字段在偏移 0，100 字节、NUL 填充）。
     * 不整包解压——只要读到名字就够了。认不出回落成「文件名去扩展名」，再认不出则报错让人确认。</p>
     */
    static String detectVersion(String filename, byte[] content) {
        return detectVersion(filename, content, null);
    }

    /**
     * 规则版（件③）：{@code rule} 带 versionRegex 时对顶级目录名做**后处理**（抽语义版本）；
     * 正则不匹配 = 识别失败（null → 调用处报错带顶级条目清单）。无规则 = 顶级目录名原样（现行为）。
     * 「文件名去扩展名」的兜底不做正则后处理——它本身已是尽力而为的猜测。
     */
    static String detectVersion(String filename, byte[] content, PackRule rule) {
        String lower = filename.toLowerCase(Locale.ROOT);
        String top = null;
        try {
            if (lower.endsWith(".zip")) {
                top = topLevelOfZip(content);
            } else {
                top = topLevelOfTarGz(content);
            }
        } catch (IOException | RuntimeException ignored) {
            // 包损坏 / 不是压缩包：下面按文件名兜底，兜不出来就在调用处报错
        }
        if (top != null && !top.isBlank()) {
            return applyVersionRegex(rule, top);
        }
        String base = filename.replaceAll("(?i)\\.(zip|tar\\.gz|tgz)$", "").trim();
        return base.isEmpty() ? null : base;
    }

    private static String topLevelOfZip(byte[] content) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName();
                if (name == null || name.isBlank() || name.startsWith("__MACOSX")) {
                    continue;
                }
                return topLevel(name);
            }
        }
        return null;
    }

    private static String topLevelOfTarGz(byte[] content) throws IOException {
        try (InputStream gz = new GZIPInputStream(new ByteArrayInputStream(content))) {
            byte[] header = new byte[512];
            int read = gz.readNBytes(header, 0, header.length);
            if (read < 512) {
                return null;
            }
            int end = 0;
            while (end < 100 && header[end] != 0) {
                end++;
            }
            String name = new String(header, 0, end, StandardCharsets.UTF_8).trim();
            return name.isEmpty() ? null : topLevel(name);
        }
    }

    /** `apache-jmeter-5.6.3/bin/jmeter` → `apache-jmeter-5.6.3`；无斜杠则原样。 */
    private static String topLevel(String entryName) {
        String cleaned = entryName.replace('\\', '/');
        while (cleaned.startsWith("./")) {
            cleaned = cleaned.substring(2);
        }
        int slash = cleaned.indexOf('/');
        return slash > 0 ? cleaned.substring(0, slash) : cleaned;
    }

    /** 按文件名推 MIME（**包内可见**：匿名下载口同一个包里的兄弟类要用同一份推导，不写第二遍）。 */
    static String contentTypeOf(String filename) {
        String lower = filename == null ? "" : filename.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".zip")) {
            return "application/zip";
        }
        if (lower.endsWith(".tar.gz") || lower.endsWith(".tgz")) {
            return "application/gzip";
        }
        return "application/octet-stream";
    }

    private static String sha256(byte[] bytes) {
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
}
