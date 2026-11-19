package com.bb_docs.hermitix.orbit.data;

import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.config.SysConfigOverrides;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * **可运行期切换**的文件存储：把后端选择（本地磁盘 / S3 对象存储）收在一个薄委托里，
 * 「基础配置 » 存储与缓存」改了开关或地址后调 {@link #reload()} 就地重建——**不必重启**。
 *
 * <p><b>切换的代价要心里有数</b>：切换后端**不迁移已有文件**——切到 S3 前写在本地磁盘上的文件、
 * 或反之，都仍留在原后端，按存储键读取时会找不到。所以这是**运维开关**（如临时启用对象存储），
 * 生产上跨后端迁移仍应走数据搬迁，而不是靠切开关。</p>
 *
 * @author aspinacher
 * @since 2026-10-15
 */
public final class SwitchableFileStore implements FileStore, Reloadable {

    private static final Logger log = LoggerFactory.getLogger(SwitchableFileStore.class);

    private final PlatformConfig config;
    private final SystemConfigStore store;
    private volatile FileStore current;
    /**
     * **启动装配要能容忍坏凭据**：构造时若抛错会让应用起不来（`HermitixApplication` 在装配期 new 它）。
     * 所以启动首次调用走「只 warn、不抛」的宽松档，之后由「保存配置」触发的 reload 才严格执行拒绝启用。
     */
    private boolean booting = true;

    public SwitchableFileStore(PlatformConfig config, SystemConfigStore store) {
        this.config = config;
        this.store = store;
        reload();
        this.booting = false;
    }

    /**
     * 重建后端（保存基础配置 / 启动时都会走到）。
     *
     * <p><b>S-170 起「凭据探活不过就拒绝切换」</b>：以前这里对任何失败都只 {@code log.warn + 保留原后端}，
     * 而 {@code FileStores.create} 在配置**残缺**时抛错、在凭据**错误**时却能建出实例
     * （错凭据要到第一次真读写才 403）。于是把 `storage.s3.accessKey` 写成平台登录名时，
     * 开关一开就"切成功了"——错误凭据静默生效，故障被推到用户上传第一个文件那一刻。</p>
     *
     * <p>现在：建出来后先 {@link FileStore#probe()}，**探活不过就保留原后端并抛错**，
     * 让「保存配置」这个动作当场失败。区分两种失败：</p>
     * <ul>
     *   <li><b>配置残缺</b>（没填端点 / 密钥）→ 仍只是 warn + 保留原后端。
     *       「先开开关、后面再填地址」是合理的中间态，为此让保存失败是过度拦截；</li>
     *   <li><b>探活不过</b>（凭据被拒）→ <b>拒绝启用</b>。地址填齐了却仍被拒，只能是值不对，
     *       没有"半对"的可能，静默生效只会把故障推给用户。</li>
     * </ul>
     */
    @Override
    public synchronized void reload() {
        SysConfigOverrides.apply(config, store);
        FileStore next;
        try {
            next = FileStores.create(config);
        } catch (RuntimeException ex) {
            // 配置不完整（如开了对象存储却没填端点 / 密钥）不该让「保存配置」整个失败——保留原后端并记错
            log.warn("文件存储后端切换失败（配置不完整），保留原后端（{}）：{}",
                    current == null ? "?" : current.backend(), ex.getMessage());
            return;
        }
        String problem = next.probe();
        if (problem != null) {
            log.error("拒绝切换到 {} 后端：{}", next.backend(), problem);
            if (booting) {
                // **启动期不抛，且必须回落**：抛了应用起不来；但若直接 return 而不设 current，
                // 这台实例在修好凭据前会一直 NPE（current == null）。故明确落到本地磁盘。
                log.error("启动期改用本地磁盘；去「系统设置 → 基础配置」改对凭据后保存即生效");
                current = new LocalFileStore(config.uploadDir);
                return;
            }
            throw new IllegalStateException(problem);
        }
        current = next;
        log.info("文件存储后端已应用：{}", next.backend());
    }

    @Override
    public String save(String namespace, String filename, byte[] content) {
        return current.save(namespace, filename, content);
    }

    @Override
    public byte[] read(String key) {
        return current.read(key);
    }

    @Override
    public void delete(String key) {
        current.delete(key);
    }

    @Override
    public String presignGet(String key, long ttlSeconds) {
        return current.presignGet(key, ttlSeconds);
    }

    @Override
    public String backend() {
        return current.backend();
    }
}
