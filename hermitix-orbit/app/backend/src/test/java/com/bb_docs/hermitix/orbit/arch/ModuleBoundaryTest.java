package com.bb_docs.hermitix.orbit.arch;

import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import org.junit.jupiter.api.Test;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

/**
 * 模块边界机械校验（44 册 §9.4：ArchUnit 替代自研架构脚本）。
 *
 * <p>S-310/44 册：热加载/装插/市场/签名机制已退役——内核不得再引用这些类；
 * plugin 包不得引用 web 层路由实现（内核管理面走 ScriptContext 门面）。</p>
 */
class ModuleBoundaryTest {

    private final ClassFileImporter importer =
            new ClassFileImporter().withImportOption(new ImportOption.DoNotIncludeTests());

    @Test
    void kernelDoesNotDependOnRemovedPluginLifecycleMechanisms() {
        ArchRule rule = noClasses().that().resideInAPackage("com.bb_docs.hermitix.orbit..")
                .should().dependOnClassesThat().haveNameMatching(".*Plugin(Installer|Market|SignatureVerifier|PackageSigner).*")
                .allowEmptyShould(true);
        rule.check(importer.importPackages("com.bb_docs.hermitix.orbit"));
    }

    @Test
    void pluginPackageDoesNotDependOnWebRouteImplementations() {
        ArchRule rule = noClasses().that().resideInAPackage("com.bb_docs.hermitix.orbit.plugin..")
                .should().dependOnClassesThat().haveNameMatching(".*orbit\\.web\\..*Routes")
                .allowEmptyShould(true);
        rule.check(importer.importPackages("com.bb_docs.hermitix.orbit"));
    }

    @Test
    void pluginKernelSurfaceStaysRegistered() {
        // 注册表面白名单之外，内核其他类不得直接 import plugin 内部实现类
        ArchRule rule = noClasses().that().resideOutsideOfPackage("com.bb_docs.hermitix.orbit.plugin..")
                .and().resideInAPackage("com.bb_docs.hermitix.orbit..")
                .should().dependOnClassesThat().haveNameMatching(
                        ".*orbit\\.plugin\\.(?!(PluginRuntime|PluginRegistry|PluginLoader|PluginMenus|PluginPermissions|PluginManifest|PluginSupport|PluginRoutes|PluginArchives|PluginDependencyOrder|EventInvoker|HookInvoker|TaskScheduler)).*")
                .allowEmptyShould(true);
        rule.check(importer.importPackages("com.bb_docs.hermitix.orbit"));
    }
}
