package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.data.ProjectConfigStore;
import com.bb_docs.hermitix.orbit.data.ScopedFileStores;
import com.bb_docs.hermitix.orbit.data.StorageSettings;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.script.ScriptContext;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * **项目级对象存储**的内核路由：读生效值 / 写项目覆盖（与全局 `storage.*` 同键空间）。
 *
 * <p>语义与「基础配置」一致——**空值即清除该项，回落到全局**；项目一个都没配则完全等同全局。
 * 写权限要求「ADMIN 或该项目 MAINTAINER」（内核锚定角色判定，不引用插件权限码）。</p>
 *
 * <p>密钥（`storage.s3.secretKey`）**不回传**：GET 只给「是否已设置」（`secretSet`）；PUT 时若请求体
 * 里带了该键就写入、没带就不动——这样界面上的密钥框留空不会把已存密钥清掉。</p>
 *
 * @author aspinacher
 * @since 2026-10-16
 */
public class ProjectStorageRoutes {

    private static final String SECRET_KEY = "storage.s3.secretKey";
    private static final String PREFIX = "storage.";

    private final ProjectConfigStore projectConfigStore;
    private final ScopedFileStores scopedFileStores;

    public ProjectStorageRoutes(ProjectConfigStore projectConfigStore, ScopedFileStores scopedFileStores) {
        this.projectConfigStore = projectConfigStore;
        this.scopedFileStores = scopedFileStores;
    }

    public void register(Router router) {
        router.add("GET", "/api/v1/projects/{slug}/storage", ctx -> get(ctx));
        router.add("PUT", "/api/v1/projects/{slug}/storage", ctx -> put(ctx));
    }

    /** 读：项目的**覆盖项**（密钥除外）+ 是否已设密钥 + **生效值**（合并后，密钥除外）。 */
    private Object get(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        long projectId = projectId(ctx);

        Map<String, String> raw = projectConfigStore.all(projectId);
        boolean secretSet = raw.get(SECRET_KEY) != null && !raw.get(SECRET_KEY).isEmpty();
        Map<String, String> overrides = storageOnly(raw);
        overrides.remove(SECRET_KEY);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("overrides", overrides);
        result.put("secretSet", secretSet);
        result.put("effective", effectiveOf(scopedFileStores.effective(projectId)));
        return ctx.ok(result);
    }

    /** 写：只接受 `storage.*` 键；空值清除该项（回落全局）；随后让该项目缓存失效、下次访问重建。 */
    private Object put(ScriptContext ctx) {
        TenancySupport.requireProjectManage(ctx);
        long projectId = projectId(ctx);

        Map<String, String> values = new LinkedHashMap<>();
        ctx.request.body().forEach((key, value) -> {
            if (key.startsWith(PREFIX)) {
                values.put(key, value == null ? null : value.toString());
            }
        });
        projectConfigStore.putAll(projectId, values);
        scopedFileStores.invalidate(projectId);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("saved", true);
        result.put("effective", effectiveOf(scopedFileStores.effective(projectId)));
        return ctx.ok(result);
    }

    /** 生效设置 → 与全局同名的扁平键（**不含密钥**），便于界面复用「基础配置」的字段渲染。 */
    private static Map<String, String> effectiveOf(StorageSettings settings) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("storage.s3.enabled", settings.isS3() ? "true" : "false");
        values.put("storage.backend", settings.backend());
        values.put("storage.s3.endpoint", nz(settings.s3Endpoint()));
        values.put("storage.s3.bucket", nz(settings.s3Bucket()));
        values.put("storage.s3.region", nz(settings.s3Region()));
        values.put("storage.s3.accessKey", nz(settings.s3AccessKey()));
        return values;
    }

    private static Map<String, String> storageOnly(Map<String, String> all) {
        Map<String, String> result = new LinkedHashMap<>();
        all.forEach((key, value) -> {
            if (key.startsWith(PREFIX)) {
                result.put(key, value);
            }
        });
        return result;
    }

    private static long projectId(ScriptContext ctx) {
        return ((Number) ctx.project.get("id")).longValue();
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
