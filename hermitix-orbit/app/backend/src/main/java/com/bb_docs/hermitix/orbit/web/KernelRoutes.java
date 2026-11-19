package com.bb_docs.hermitix.orbit.web;

import com.bb_docs.hermitix.orbit.auth.AuthRoutes;
import com.bb_docs.hermitix.orbit.auth.sso.SsoRoutes;
import com.bb_docs.hermitix.orbit.config.PlatformConfig;
import com.bb_docs.hermitix.orbit.data.CacheStore;
import com.bb_docs.hermitix.orbit.data.Database;
import com.bb_docs.hermitix.orbit.data.ProjectConfigStore;
import com.bb_docs.hermitix.orbit.data.ScopedFileStores;
import com.bb_docs.hermitix.orbit.data.MessagePreferenceStore;
import com.bb_docs.hermitix.orbit.data.LoginProviderStore;
import com.bb_docs.hermitix.orbit.data.MessageStore;
import com.bb_docs.hermitix.orbit.data.ProjectIterationStore;
import com.bb_docs.hermitix.orbit.data.ProjectMemberStore;
import com.bb_docs.hermitix.orbit.data.ProjectRoleAdminStore;
import com.bb_docs.hermitix.orbit.data.ProjectStore;
import com.bb_docs.hermitix.orbit.data.SystemStore;
import com.bb_docs.hermitix.orbit.data.SysUploadStore;
import com.bb_docs.hermitix.orbit.data.TotpStore;
import com.bb_docs.hermitix.orbit.data.SystemConfigStore;
import com.bb_docs.hermitix.orbit.plugin.PluginInstaller;
import com.bb_docs.hermitix.orbit.plugin.PluginMarket;
import com.bb_docs.hermitix.orbit.plugin.PluginRegistry;
import com.bb_docs.hermitix.orbit.plugin.PluginRuntime;
import com.bb_docs.hermitix.orbit.router.Router;
import com.bb_docs.hermitix.orbit.security.Authenticator;
import com.bb_docs.hermitix.orbit.security.JwtService;

/**
 * 注册**内核路由**：系统自述（{@link SystemRoutes}）、认证（{@link AuthRoutes}）、工作空间（{@link TenancyRoutes}）。
 *
 * <p>内核路由与插件路由**分开注册**——插件运行时在内核路由之后取「记号」，热加载只回滚记号之后的插件路由，
 * 内核路由不受影响（见 `插件机制设计.md`）。这些路由**不属任何插件**，零插件时也在。</p>
 *
 * @author aspinacher
 * @since 2026-10-08
 */
public final class KernelRoutes {

    private KernelRoutes() {
    }

    /** 把内核路由注册进路由表。 */
    public static void register(Router router, PlatformConfig config, Database database,
                                SystemConfigStore configStore, PluginRegistry registry,
                                PluginInstaller installer, PluginMarket market, PluginRuntime runtime,
                                CacheStore cache, ScopedFileStores scopedFiles,
                                ProjectConfigStore projectConfigStore,
                                JwtService jwt, Authenticator authenticator, LayoutRoutes layoutRoutes) {
        // 系统自述：健康检查 / 系统状态 / 基础配置 / 接口清单 —— 登录页与运维探针依赖它，必须零插件可用。
        // 插件管理组件只为描述**能力面**（这个部署支持上传安装 / 市场 / 重扫吗），不改变内核路由的可用性。
        new SystemRoutes(config, database, configStore, registry, installer, market, runtime,
                cache, scopedFiles).register(router);
        // 编辑器上传：长文本（Markdown）里的插图与任意格式附件（登录上传 + 匿名 token 读）
        new UploadRoutes(new SysUploadStore(database)).register(router);
        // 首页数据看板：聚合内核内置 + 各插件清单声明的报表小组件（原生报表，替代 Grafana 内嵌）
        new DashboardRoutes(registry, database).register(router);
        // 认证：注册 / 登录 / 登出 / 改密（内核只认身份；权限点归插件）
        new AuthRoutes(jwt, authenticator, config, configStore, new TotpStore(database)).register(router);
        // 登录方式（SSO）：OAuth2/OIDC（含预设）+ LDAP/AD + SAML 2.0（内核特性，零插件也在）
        new SsoRoutes(jwt, config, new LoginProviderStore(database)).register(router);
        // 工作空间：被测系统 / 项目 / 成员 / 项目角色（项目级请求的当前项目由 ProjectResolver 解析）
        new TenancyRoutes(registry, projectConfigStore, scopedFiles,
                new ProjectIterationStore(database),
                new ProjectMemberStore(database),
                new ProjectRoleAdminStore(database),
                new SystemStore(database),
                new ProjectStore(database)).register(router);
        // 站内消息中心（S-79）：收件侧 /me/messages + 通知偏好 + 页头聚合（写入方唯一＝NotifyKit）
        new MessageRoutes(new MessageStore(database), new MessagePreferenceStore(database)).register(router);
        // 工作类型取值集（S-86 P0 数据化）：GET /api/v1/work-types——真源 sys_work_type，回落内置八项
        new WorkTypeRoutes(database).register(router);
        // 布局方案（S-58）：布局＝数据——catalog（可编排菜单）/ active（生效方案）/ 方案 CRUD
        layoutRoutes.register(router);
    }
}
