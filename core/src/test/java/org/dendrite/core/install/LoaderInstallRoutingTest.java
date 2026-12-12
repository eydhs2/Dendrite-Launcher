package org.dendrite.core.install;

import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 「目录声明」与「安装路由」的一致性护栏。
 *
 * <p>为什么值得单独一个测试类：{@code implemented=true} 是**对用户的承诺**。
 * 一旦目录里标了 true、而 grpc 层没有任何分支能接住它，用户点安装只会拿到 UNIMPLEMENTED；
 * 反过来标了 false 却其实能装，又白白劝退用户。这类不一致不会报错、只会静默错，
 * 所以把"每个 kind 恰好落到一条安装路径"钉成不变量。
 */
class LoaderInstallRoutingTest {

    /** 这个 kind 在本仓库里能落到几条安装路径上（0 表示只能手动装）。 */
    private static List<String> routesOf(LoaderCatalog.Descriptor descriptor) {
        LoaderKind kind = descriptor.kind();
        List<String> routes = new ArrayList<>();
        if (kind == LoaderKind.LOADER_KIND_VANILLA) {
            routes.add("VanillaInstaller");
        }
        if (MetaLoaderInstaller.Flavor.of(kind) != null) {
            routes.add("MetaLoaderInstaller/" + MetaLoaderInstaller.Flavor.of(kind));
        }
        if (ForgeInstaller.Flavor.of(kind) != null) {
            routes.add("ForgeInstaller/" + ForgeInstaller.Flavor.of(kind));
        }
        if (GitHubReleaseInstaller.Flavor.of(kind) != null) {
            routes.add("GitHubReleaseInstaller/" + GitHubReleaseInstaller.Flavor.of(kind));
        }
        if (LiteLoaderInstaller.handles(descriptor.id())) {
            routes.add("LiteLoaderInstaller");
        }
        return routes;
    }

    @Test
    void everyImplementedLoaderHasExactlyOneInstallRoute() {
        for (LoaderCatalog.Descriptor descriptor : LoaderCatalog.all()) {
            List<String> routes = routesOf(descriptor);
            if (descriptor.implemented()) {
                assertEquals(1, routes.size(),
                        descriptor.id() + " 标了 implemented=true，必须恰好有一条安装路径，实际=" + routes);
            } else {
                assertTrue(routes.isEmpty(),
                        descriptor.id() + " 标了 implemented=false，却有安装路径在接它：" + routes);
            }
        }
    }

    @Test
    void everyLoaderWithoutRouteIsMarkedUnimplemented() {
        for (LoaderCatalog.Descriptor descriptor : LoaderCatalog.all()) {
            boolean routable = !routesOf(descriptor).isEmpty();
            assertEquals(routable, descriptor.implemented(),
                    descriptor.id() + "：implemented=" + descriptor.implemented()
                            + "，但路由=" + routesOf(descriptor));
        }
    }

    @Test
    void displayNamesAgreeBetweenCatalogAndInstallers() {
        for (LoaderCatalog.Descriptor descriptor : LoaderCatalog.all()) {
            MetaLoaderInstaller.Flavor meta = MetaLoaderInstaller.Flavor.of(descriptor.kind());
            if (meta != null) {
                assertEquals(descriptor.displayName(), meta.displayName(),
                        descriptor.id() + " 的展示名与 MetaLoaderInstaller 不一致");
            }
            ForgeInstaller.Flavor forge = ForgeInstaller.Flavor.of(descriptor.kind());
            if (forge != null) {
                assertEquals(descriptor.displayName(), forge.displayName(),
                        descriptor.id() + " 的展示名与 ForgeInstaller 不一致");
            }
            GitHubReleaseInstaller.Flavor release =
                    GitHubReleaseInstaller.Flavor.of(descriptor.kind());
            if (release != null) {
                assertEquals(descriptor.displayName(), release.displayName(),
                        descriptor.id() + " 的展示名与 GitHubReleaseInstaller 不一致");
            }
        }
    }

    @Test
    void githubReleaseListedLoadersAreOnlyForListing() {
        // GitHubReleaseCatalog 只负责"列出有哪些发行版"；能安装与否要看
        // GitHubReleaseInstaller.Flavor。2026-12 起这两个加载器已从安装目录裁剪，
        // 但「能列出发行版」与「进不进安装选择器」是两件事：列表能力保留（识别已装版本、
        // 未来恢复时仍可用），安装入口不再暴露。
        assertTrue(GitHubReleaseCatalog.handles("morrow"));
        assertNull(GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_MORROW));
        assertNull(LoaderCatalog.byId("morrow"), "Morrow 已从安装目录裁剪");

        assertTrue(GitHubReleaseCatalog.handles("forbric"));
        assertNotNull(GitHubReleaseInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORBRIC));
        assertNull(LoaderCatalog.byId("forbric"), "Forbric 已从安装目录裁剪");
    }

    @Test
    void loaderIdsAreStableForRuleFilesAndFrontend() {
        // 规则文件、模组来源识别都按 id 匹配，不能大小写漂移（只检查目录内的加载器）
        for (LoaderCatalog.Descriptor descriptor : LoaderCatalog.all()) {
            assertEquals(descriptor.id(), descriptor.id().toLowerCase(Locale.ROOT));
            assertNotNull(LoaderCatalog.byId(descriptor.id().toUpperCase(Locale.ROOT)),
                    "按大写 id 也要查得到：" + descriptor.id());
        }
        assertNull(LoaderCatalog.byId("LEGACYFABRIC"), "已裁剪项按 id 查不到");
        assertNull(LoaderCatalog.byId("CLEANROOM"), "已裁剪项按 id 查不到");
    }
}
