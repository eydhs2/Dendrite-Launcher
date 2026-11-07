package org.aether.core.install;

import org.aether.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 元数据型加载器安装器的纯逻辑测试。
 *
 * <p>联网下载与落盘由 {@code NetworkSmokeTest} / 冒烟客户端覆盖；
 * 这里只盯住两个最容易出错、又不报错的点：**版本排序**与**加载器映射**。
 */
class MetaLoaderInstallerTest {

    @Test
    void flavorMappingCoversExactlyTheTwoMetaLoaders() {
        assertEquals(MetaLoaderInstaller.Flavor.FABRIC,
                MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_FABRIC));
        assertEquals(MetaLoaderInstaller.Flavor.QUILT,
                MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_QUILT));

        // 其它加载器要走各自的路径（installer / agent），不能误落到这里
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORGE));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_NEOFORGE));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_OPTIFINE));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORBRIC));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_MORROW));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_VANILLA));
    }

    @Test
    void flavorExposesDisplayNameAndProtoKind() {
        assertEquals("Fabric", MetaLoaderInstaller.Flavor.FABRIC.displayName());
        assertEquals("Quilt", MetaLoaderInstaller.Flavor.QUILT.displayName());
        assertEquals(LoaderKind.LOADER_KIND_FABRIC, MetaLoaderInstaller.Flavor.FABRIC.kind());
        assertEquals(LoaderKind.LOADER_KIND_QUILT, MetaLoaderInstaller.Flavor.QUILT.kind());
    }

    @Test
    void versionComparisonPutsNewerFirst() {
        // 数字段按数值比：0.9 < 0.10（按字符串比会反过来）
        assertTrue(MetaLoaderInstaller.compareVersions("0.10.0", "0.9.0") > 0);
        assertTrue(MetaLoaderInstaller.compareVersions("0.24.0", "0.23.1") > 0);
        assertTrue(MetaLoaderInstaller.compareVersions("0.20.0", "0.19.5") > 0);
        // 正式版比同号预发布版新
        assertTrue(MetaLoaderInstaller.compareVersions("0.20.0", "0.20.0-beta.9") > 0);
        assertTrue(MetaLoaderInstaller.compareVersions("0.20.0-beta.9", "0.20.0-beta.7") > 0);
        assertEquals(0, MetaLoaderInstaller.compareVersions("0.24.0", "0.24.0"));
    }

    @Test
    void versionComparisonHandlesBuildSuffixes() {
        assertTrue(MetaLoaderInstaller.compareVersions("0.15.11", "0.15.9") > 0);
        assertTrue(MetaLoaderInstaller.compareVersions("1.0.0+build.3", "1.0.0+build.2") > 0);
    }
}
