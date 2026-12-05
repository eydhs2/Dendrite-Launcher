package org.dendrite.core.install;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.LoaderVersion;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 元数据型加载器安装器的纯逻辑测试。
 *
 * <p>联网下载与落盘由冒烟用例覆盖；这里盯住四个"出错也不报错、只是结果诡异"的点：
 * **版本排序**、**加载器映射**、**Legacy Fabric 的版本 id 命名空间**、**稳定版判定**。
 *
 * <p>夹具按 {@code meta.legacyfabric.net} 的真实响应裁剪（2026-11 实测：
 * {@code /versions/loader/1.8.9} 的数组结构与 meta.fabricmc.net 完全一致）。
 */
class MetaLoaderInstallerTest {

    /** Legacy Fabric 的 loader 列表裁剪版：一条 v2（带 sha1）、一条 v1（无 sha1）。 */
    private static final String LEGACY_FABRIC_LOADERS = """
            [
              {
                "loader": { "separator": ".", "build": 1,
                            "maven": "net.fabricmc:fabric-loader:0.15.1",
                            "version": "0.15.1", "stable": false },
                "intermediary": { "maven": "net.legacyfabric:intermediary:1.8.9",
                                  "version": "1.8.9", "stable": true },
                "launcherMeta": {
                  "version": 2,
                  "min_java_version": 8,
                  "libraries": {
                    "client": [],
                    "common": [
                      { "name": "org.ow2.asm:asm:9.6", "url": "https://maven.fabricmc.net/",
                        "sha1": "aa205cf0a06dbd8e04ece91c0b37c3f5d567546a", "size": 123598 },
                      { "name": "net.legacyfabric:intermediary:1.8.9",
                        "url": "https://maven.legacyfabric.net/",
                        "sha1": "6622ac0b22cb62b24b6484e0fcec5436bf189161", "size": 50000 }
                    ],
                    "server": []
                  },
                  "mainClass": { "client": "net.fabricmc.loader.impl.launch.knot.KnotClient" }
                }
              },
              {
                "loader": { "separator": ".", "build": 25,
                            "maven": "net.fabricmc:fabric-loader:0.14.25",
                            "version": "0.14.25", "stable": false },
                "intermediary": { "maven": "net.legacyfabric:intermediary:1.8.9",
                                  "version": "1.8.9" },
                "launcherMeta": { "version": 1, "libraries": { "client": [], "common": [] } }
              }
            ]
            """;

    /** Legacy Fabric 的 profile 裁剪版（注意 id 与 Fabric 同名）。 */
    private static final String LEGACY_FABRIC_PROFILE = """
            {
              "id": "fabric-loader-0.15.1-1.8.9",
              "inheritsFrom": "1.8.9",
              "type": "release",
              "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient",
              "libraries": [
                { "name": "net.legacyfabric:intermediary:1.8.9", "url": "https://maven.legacyfabric.net/" },
                { "name": "net.fabricmc:fabric-loader:0.15.1", "url": "https://maven.fabricmc.net/" }
              ]
            }
            """;

    @Test
    void flavorMappingCoversExactlyTheThreeMetaLoaders() {
        assertEquals(MetaLoaderInstaller.Flavor.FABRIC,
                MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_FABRIC));
        assertEquals(MetaLoaderInstaller.Flavor.QUILT,
                MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_QUILT));
        assertEquals(MetaLoaderInstaller.Flavor.LEGACY_FABRIC,
                MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_LEGACY_FABRIC));

        // 其它加载器要走各自的路径（installer / agent），不能误落到这里
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORGE));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_NEOFORGE));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_OPTIFINE));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_FORBRIC));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_MORROW));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_LITELOADER));
        assertNull(MetaLoaderInstaller.Flavor.of(LoaderKind.LOADER_KIND_VANILLA));
    }

    @Test
    void flavorExposesDisplayNameAndProtoKind() {
        assertEquals("Fabric", MetaLoaderInstaller.Flavor.FABRIC.displayName());
        assertEquals("Quilt", MetaLoaderInstaller.Flavor.QUILT.displayName());
        assertEquals("Legacy Fabric", MetaLoaderInstaller.Flavor.LEGACY_FABRIC.displayName());
        assertEquals(LoaderKind.LOADER_KIND_FABRIC, MetaLoaderInstaller.Flavor.FABRIC.kind());
        assertEquals(LoaderKind.LOADER_KIND_QUILT, MetaLoaderInstaller.Flavor.QUILT.kind());
        assertEquals(LoaderKind.LOADER_KIND_LEGACY_FABRIC,
                MetaLoaderInstaller.Flavor.LEGACY_FABRIC.kind());
    }

    @Test
    void legacyFabricUsesItsOwnMetaRootAndNamespacesVersionIds() {
        // 实测：meta.legacyfabric.net 的 v2 接口与 meta.fabricmc.net 同构
        assertEquals("https://meta.legacyfabric.net/v2",
                MetaLoaderInstaller.Flavor.LEGACY_FABRIC.metaBase());
        assertEquals("legacyfabric-", MetaLoaderInstaller.Flavor.LEGACY_FABRIC.versionIdPrefix());
        assertEquals("", MetaLoaderInstaller.Flavor.FABRIC.versionIdPrefix(),
                "Fabric 保持 profile 原样的 id，避免破坏已有安装");
        assertEquals("", MetaLoaderInstaller.Flavor.QUILT.versionIdPrefix());
    }

    @Test
    void legacyFabricProfileIdGetsNamespacedAndWrittenBack() {
        JsonObject profile = JsonParser.parseString(LEGACY_FABRIC_PROFILE).getAsJsonObject();
        String versionId = MetaLoaderInstaller.versionIdOf(
                MetaLoaderInstaller.Flavor.LEGACY_FABRIC, profile, "0.15.1", "1.8.9");

        assertEquals("legacyfabric-fabric-loader-0.15.1-1.8.9", versionId,
                "不加前缀就会与 Fabric 的 fabric-loader-<ver>-<mc> 撞名");
        assertEquals(versionId, profile.get("id").getAsString(),
                "目录名与 json 的 id 必须一致，否则启动阶段找不到版本");

        // Fabric 自己不加前缀，行为保持不变
        JsonObject fabricProfile = JsonParser.parseString(LEGACY_FABRIC_PROFILE).getAsJsonObject();
        assertEquals("fabric-loader-0.15.1-1.8.9", MetaLoaderInstaller.versionIdOf(
                MetaLoaderInstaller.Flavor.FABRIC, fabricProfile, "0.15.1", "1.8.9"));
    }

    @Test
    void versionIdFallsBackWhenProfileHasNoIdAndRejectsPathEscape() {
        JsonObject withoutId = JsonParser.parseString("{}").getAsJsonObject();
        assertEquals("legacyfabric-loader-0.15.1-1.8.9", MetaLoaderInstaller.versionIdOf(
                MetaLoaderInstaller.Flavor.LEGACY_FABRIC, withoutId, "0.15.1", "1.8.9"));
        assertEquals("legacyfabric-loader-0.15.1-1.8.9", withoutId.get("id").getAsString(),
                "兜底算出来的 id 也要写回 json");

        JsonObject alreadyNamespaced = JsonParser.parseString(
                "{\"id\":\"legacyfabric-fabric-loader-0.15.1-1.8.9\"}").getAsJsonObject();
        assertEquals("legacyfabric-fabric-loader-0.15.1-1.8.9", MetaLoaderInstaller.versionIdOf(
                MetaLoaderInstaller.Flavor.LEGACY_FABRIC, alreadyNamespaced, "0.15.1", "1.8.9"),
                "已带前缀的 id 不能再加一次前缀");

        JsonObject hostile = JsonParser.parseString(
                "{\"id\":\"../../etc/passwd\"}").getAsJsonObject();
        assertThrows(IllegalArgumentException.class, () -> MetaLoaderInstaller.versionIdOf(
                MetaLoaderInstaller.Flavor.FABRIC, hostile, "1", "1.20.1"),
                "meta 来的 id 会拼进路径，必须拒绝 .. 与分隔符");
    }

    @Test
    void legacyFabricLoaderListIsParsedAndSortedLikeFabric() {
        var array = JsonParser.parseString(LEGACY_FABRIC_LOADERS).getAsJsonArray();
        // 稳定版：列表里两条都标 stable=false（LF 的构建不标 stable），只看不稳定是否被过滤
        List<LoaderVersion> stableOnly = MetaLoaderInstaller.parseLoaderVersions(
                MetaLoaderInstaller.Flavor.LEGACY_FABRIC, array, false);
        assertTrue(stableOnly.isEmpty(), "两条都不是 stable，默认不该给：" + stableOnly);

        List<LoaderVersion> all = MetaLoaderInstaller.parseLoaderVersions(
                MetaLoaderInstaller.Flavor.LEGACY_FABRIC, array, true);
        assertEquals(List.of("0.15.1", "0.14.25"),
                all.stream().map(LoaderVersion::getVersion).toList(), "新 → 旧");
        assertTrue(all.get(0).getIsLatest(), "最新标记给第一条");
        assertFalse(all.get(0).getIsRecommended(), "不稳定构建不该被推荐");
        assertEquals("不稳定构建", all.get(0).getNote());
    }

    @Test
    void legacyFabricChecksumsComeFromLauncherMeta() {
        // Flavor 的 metaProvidesChecksums 决定是否去 launcherMeta 里收集 sha1；
        // Legacy Fabric 的 v2 条目带 sha1，所以必须走这条路（否则只能靠 maven 旁文件）
        assertEquals(MetaLoaderInstaller.Flavor.FABRIC.metaProvidesChecksums(),
                MetaLoaderInstaller.Flavor.LEGACY_FABRIC.metaProvidesChecksums(),
                "LF 与 Fabric 的 launcherMeta 结构一致");
        assertTrue(MetaLoaderInstaller.Flavor.LEGACY_FABRIC.metaProvidesChecksums());
        assertFalse(MetaLoaderInstaller.Flavor.QUILT.metaProvidesChecksums(),
                "Quilt 的 meta 不给校验和");
    }

    @Test
    void legacyFabricProfileKeepsInheritsFromAndKnotClient() {
        JsonObject profile = JsonParser.parseString(LEGACY_FABRIC_PROFILE).getAsJsonObject();
        assertEquals("1.8.9", profile.get("inheritsFrom").getAsString());
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient",
                profile.get("mainClass").getAsString());
        assertEquals(2, profile.getAsJsonArray("libraries").size());
    }

    @Test
    void nativesLibrariesResolveToPlatformClassifierInsteadOfBaseArtifact() {
        // 实测：Legacy Fabric 1.8.9 的 profile 会把 LWJGL 换成本分支打的补丁，而
        // org.lwjgl.lwjgl:lwjgl-platform 只发布 classifier 制品，用基础坐标下载必然 404
        JsonObject library = JsonParser.parseString("""
                {
                  "name": "org.lwjgl.lwjgl:lwjgl-platform:2.9.4+legacyfabric.17",
                  "url": "https://maven.legacyfabric.net/",
                  "natives": { "linux": "natives-linux", "osx": "natives-osx",
                               "windows": "natives-windows" },
                  "extract": { "exclude": [ "META-INF/" ] }
                }
                """).getAsJsonObject();

        assertTrue(MetaLoaderInstaller.isNativesLibrary(library));
        String classifier = MetaLoaderInstaller.nativesClassifier(library);
        assertNotNull(classifier);
        assertTrue(classifier.matches("natives-(windows|linux|osx)"), classifier);

        MavenCoords coords = new MavenCoords("org.lwjgl.lwjgl", "lwjgl-platform",
                "2.9.4+legacyfabric.17", classifier, "jar");
        assertEquals("org/lwjgl/lwjgl/lwjgl-platform/2.9.4+legacyfabric.17/"
                        + "lwjgl-platform-2.9.4+legacyfabric.17-" + classifier + ".jar",
                coords.relativePath());

        JsonObject plain = JsonParser.parseString("{\"name\":\"a.b:c:1\"}").getAsJsonObject();
        assertFalse(MetaLoaderInstaller.isNativesLibrary(plain), "普通库不是 natives 库");
        assertNull(MetaLoaderInstaller.nativesClassifier(plain));
        assertFalse(MetaLoaderInstaller.isNativesLibrary(JsonParser.parseString(
                "{\"name\":\"a.b:c:1\",\"natives\":{}}").getAsJsonObject()),
                "空 natives 映射按普通库处理");
    }

    @Test
    void nativesLibraryWithoutEntryForThisPlatformIsSkipped() {
        String other = switch (org.dendrite.core.launch.OsRules.currentOsName()) {
            case "windows" -> "linux";
            case "osx" -> "windows";
            default -> "osx";
        };
        JsonObject otherOnly = JsonParser.parseString("{\"name\":\"a.b:c:1\",\"natives\":{\""
                + other + "\":\"natives-x\"}}").getAsJsonObject();
        assertTrue(MetaLoaderInstaller.isNativesLibrary(otherOnly));
        assertNull(MetaLoaderInstaller.nativesClassifier(otherOnly),
                "只给别的平台提供 natives 时返回 null，安装阶段跳过而不是 404 失败");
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
