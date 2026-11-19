package com.bb_docs.hermitix.orbit.plugin;

import com.bb_docs.hermitix.orbit.common.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.ObjectMapper;

import java.io.File;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 插件包的**运行期安装与卸载**。
 *
 * <p>安装是「先校验、再落盘、后热加载」：清单解析不过或签名不符的包**绝不进插件目录**
 * ——否则一次坏包会让平台下次启动直接起不来。</p>
 *
 * <p>卸载只处理**插件包（`*.zip`）**：源码目录形态（开发期）在仓库里，删它等于删源码，
 * 因此明确拒绝并提示改源码——一个接口不该有「删掉仓库文件」的能力。</p>
 *
 * @author aspinacher
 * @since 2026-10-04
 */
public class PluginInstaller {

    private static final Logger log = LoggerFactory.getLogger(PluginInstaller.class);

    /** 插件 id 会被拼进文件路径，必须严格限制——否则 `..` / `a/b` 能越出插件目录 */
    public static final Pattern ID_PATTERN = Pattern.compile("\\A[a-zA-Z0-9_-]+\\z");

    /** 插件包大小上限：插件是「清单 + 脚本 + 建表脚本」，20MB 已经很宽松 */
    public static final long MAX_PACKAGE_BYTES = 20L * 1024 * 1024;

    private final PluginRuntime runtime;
    private final PluginRegistry registry;
    private final ObjectMapper json;
    private final File pluginRoot;
    private final PluginSignatureVerifier signatures;

    public PluginInstaller(PluginRuntime runtime, PluginRegistry registry, ObjectMapper json,
                           File pluginRoot, PluginSignatureVerifier signatures) {
        this.runtime = runtime;
        this.registry = registry;
        this.json = json;
        this.pluginRoot = pluginRoot;
        this.signatures = signatures;
    }

    /**
     * 安装或升级（同 id 直接覆盖）。
     *
     * @param content 上传的插件包字节
     * @param signature Base64 签名；开启签名校验时必填
     * @return 安装结果
     */
    public Map<String, Object> install(byte[] content, String signature) {
        return install(content, signature, "upload.zip");
    }

    /**
     * 安装（可给出**原文件名**以决定落盘扩展名）：Java 插件是 `.jar`、脚本插件是 `.zip`——必须**按原名落盘**，
     * 否则同一个 id 会同时留下 `.jar` 与 `.zip` 两件产物、热加载时重复装载（SQL 目录重复 key 等）。
     *
     * @param fileName 原文件名（据其扩展名决定落盘名）；空 / `.zip` 按 `.zip`
     */
    public Map<String, Object> install(byte[] content, String signature, String fileName) {
        if (content == null || content.length == 0) {
            throw ApiException.invalid("插件包内容为空");
        }
        if (content.length > MAX_PACKAGE_BYTES) {
            throw ApiException.invalid("插件包过大（上限 " + MAX_PACKAGE_BYTES / 1024 / 1024 + "MB）");
        }
        if (signatures != null) {
            signatures.verify(content, signature);
        }

        String extension = fileName != null && fileName.toLowerCase().endsWith(".jar") ? ".jar" : ".zip";
        File staging = new File(pluginRoot, ".staging");
        File uploaded = new File(staging, "upload.zip");
        try {
            staging.mkdirs();
            Files.write(uploaded.toPath(), content);
            PluginManifest manifest;
            try {
                manifest = readManifest(PluginArchives.extract(uploaded, new File(staging, "content")));
            } catch (ApiException ex) {
                throw ex;
            } catch (Exception ex) {
                // 坏 zip 是**调用方**的问题，回 1001 并说清，别让它变成 1007 内部错误
                throw ApiException.invalid("插件包无法解压：" + ex.getMessage());
            }
            String id = manifest.id;
            validateId(id);
            if (new File(pluginRoot, id).isDirectory()) {
                throw ApiException.invalid("插件「" + id + "」以源码目录形式存在，请直接改源码目录（安装接口只处理插件包）");
            }
            File target = new File(pluginRoot, id + extension);
            // 换扩展名（jar ↔ zip）时清掉另一件同名产物：否则同一 id 双产物、热加载时重复装载
            File stale = new File(pluginRoot, id + (".jar".equals(extension) ? ".zip" : ".jar"));
            if (stale.isFile()) {
                PluginArchives.deleteQuietly(stale);
            }
            // 同 id 重装：jar 正被运行中的类加载器占用（Windows 锁文件），先释放再落盘
            releaseLoader(id);
            if (!uploaded.renameTo(target)) {
                Files.write(target.toPath(), content);
            }
            log.info("已安装插件包：{}（{} {}）", target.getName(), manifest.name, manifest.version);
            runtime.reload();
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("id", id);
            result.put("name", manifest.name);
            result.put("version", manifest.version);
            result.put("reloaded", true);
            return result;
        } catch (java.io.IOException ex) {
            throw ApiException.business("写入插件包失败：" + ex.getMessage());
        } finally {
            PluginArchives.deleteQuietly(staging);
        }
    }

    /**
     * 卸载插件包。
     *
     * @param id 插件 id
     * @return 卸载结果
     */
    public Map<String, Object> uninstall(String id) {
        validateId(id);
        // 插件包有 .zip（脚本 / 目录插件）与 .jar（Java 插件）两种——安装按原扩展名落盘，卸载也要两种都认
        File packageFile = new File(pluginRoot, id + ".zip");
        if (!packageFile.isFile()) {
            File jar = new File(pluginRoot, id + ".jar");
            if (!jar.isFile()) {
                if (new File(pluginRoot, id).isDirectory()) {
                    throw ApiException.business("插件「" + id + "」以源码目录形式存在，请在源码里删除（卸载接口只处理插件包）");
                }
                throw ApiException.notFound("插件不存在：" + id);
            }
            packageFile = jar;
        }
        List<String> dependents = registry.dependentsOf(id);
        if (!dependents.isEmpty()) {
            throw ApiException.business("有插件依赖「" + id + "」，请先卸载或禁用它们：" + String.join(", ", dependents));
        }
        // Windows 下运行中的 jar 被类加载器占用、删不掉——先放掉它的类加载器
        releaseLoader(id);
        if (!packageFile.delete()) {
            throw ApiException.business("删除插件包失败：" + packageFile.getName());
        }
        PluginArchives.deleteQuietly(new File(pluginRoot, ".work/" + id));
        log.info("已卸载插件：{}", id);
        runtime.reload();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", id);
        result.put("uninstalled", true);
        return result;
    }

    /** id 会被拼进路径，必须白名单校验。 */
    public static void validateId(String id) {
        if (id == null || !ID_PATTERN.matcher(id).matches()) {
            throw ApiException.invalid("插件 id 不合法：" + id);
        }
    }

    /** 关闭某插件（jar）自带的类加载器：Windows 下它占用 jar 文件句柄，删除 / 替换前必须先放掉。 */
    private void releaseLoader(String id) {
        ClassLoader appLoader = PluginLoader.class.getClassLoader();
        for (PluginLoader.LoadedPlugin plugin : registry.all()) {
            if (id.equals(plugin.manifest == null ? null : plugin.manifest.id)
                    && plugin.classLoader instanceof java.net.URLClassLoader urlLoader
                    && plugin.classLoader != appLoader) {
                try {
                    urlLoader.close();
                } catch (Exception ignored) {
                    // 关不掉也继续尝试
                }
            }
        }
    }

    private PluginManifest readManifest(File directory) {
        File manifestFile = new File(directory, "plugin.json");
        if (!manifestFile.isFile()) {
            throw ApiException.invalid("插件包缺少 plugin.json");
        }
        PluginManifest manifest;
        try {
            manifest = json.readValue(manifestFile, PluginManifest.class);
        } catch (Exception ex) {
            throw ApiException.invalid("plugin.json 解析失败：" + ex.getMessage());
        }
        if (manifest.id == null || manifest.id.isEmpty()) {
            throw ApiException.invalid("plugin.json 缺少 id");
        }
        return manifest;
    }
}
