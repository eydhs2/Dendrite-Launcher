package org.dendrite.core.content;

import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CurseForge 客户端测试。
 *
 * <p>离线部分只覆盖**纯映射逻辑**（加载器编号、classId、CDN 地址重建），这部分最容易写错
 * 又不影响编译；联网部分验证镜像端点真实可用，并且与 Modrinth 的同版本文件 SHA1 一致。
 */
class CurseForgeClientTest {

    // ------------------------------------------------------------------
    //  离线：映射与地址重建
    // ------------------------------------------------------------------

    @Test
    void loaderTypesMatchCurseForgeNumbers() {
        assertEquals(1, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_FORGE));
        assertEquals(3, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_LITELOADER));
        assertEquals(4, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_FABRIC));
        assertEquals(5, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_QUILT));
        assertEquals(6, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_NEOFORGE));

        // 跨加载器与原版没有编号：0 表示不加筛选，避免被筛成空结果
        assertEquals(0, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_FORBRIC));
        assertEquals(0, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_MORROW));
        assertEquals(0, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_VANILLA));
        assertEquals(0, CurseForgeClient.modLoaderType(LoaderKind.LOADER_KIND_UNSPECIFIED));
        assertEquals(0, CurseForgeClient.modLoaderType(null));
    }

    @Test
    void classIdsCoverProjectTypes() {
        assertEquals(6, CurseForgeClient.classIdOf("mod"));
        assertEquals(4471, CurseForgeClient.classIdOf("modpack"));
        assertEquals(12, CurseForgeClient.classIdOf("resourcepack"));
        assertEquals(6552, CurseForgeClient.classIdOf("shader"));
        assertEquals(17, CurseForgeClient.classIdOf("world"));
        assertEquals(6, CurseForgeClient.classIdOf(""), "空类型默认按模组处理");
        assertEquals(6, CurseForgeClient.classIdOf(null));
        assertEquals(6, CurseForgeClient.classIdOf("MOD"), "大小写不敏感");
    }

    @Test
    void loaderTagsFromFileMetadata() {
        assertEquals(LoaderKind.LOADER_KIND_FABRIC, CurseForgeClient.fromLoaderName("Fabric"));
        assertEquals(LoaderKind.LOADER_KIND_QUILT, CurseForgeClient.fromLoaderName("Quilt"));
        assertEquals(LoaderKind.LOADER_KIND_NEOFORGE, CurseForgeClient.fromLoaderName("NeoForge"));
        // 文件元数据里还有 Client / 版本号等标签，都不是加载器
        assertEquals(LoaderKind.LOADER_KIND_UNSPECIFIED, CurseForgeClient.fromLoaderName("Client"));
        assertEquals(LoaderKind.LOADER_KIND_UNSPECIFIED, CurseForgeClient.fromLoaderName("1.20.1"));
        assertEquals(LoaderKind.LOADER_KIND_UNSPECIFIED, CurseForgeClient.fromLoaderName(null));
    }

    @Test
    void cdnUrlFollowsCurseForgeLayout() {
        // 真实规则：https://edge.forgecdn.net/files/<id/1000>/<id%1000>/<fileName>
        assertEquals(
                "https://edge.forgecdn.net/files/6260/639/sodium-fabric-0.5.13%2Bmc1.20.1.jar",
                CurseForgeClient.cdnUrl(6260639, "sodium-fabric-0.5.13+mc1.20.1.jar"),
                "fileId 拆分与 '+' 转义都要正确，否则必然 404");
        assertEquals(
                "https://edge.forgecdn.net/files/8888/37/sodium-fabric-0.9.2%2Bmc26.3.jar",
                CurseForgeClient.cdnUrl(8888037, "sodium-fabric-0.9.2+mc26.3.jar"));
        assertEquals("", CurseForgeClient.cdnUrl(0, "x.jar"), "没有 fileId 就别拼地址");
        assertEquals("", CurseForgeClient.cdnUrl(123, ""), "没有文件名也别拼");
    }

    @Test
    void backendDescriptionReflectsKeyPresence() {
        assertTrue(new CurseForgeClient("").backendDescription().contains("免 Key"));
        assertTrue(new CurseForgeClient("some-key").backendDescription().contains("Key"));
    }

    // ------------------------------------------------------------------
    //  联网（DENDRITE_SMOKE=true）
    // ------------------------------------------------------------------

    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void searchHitsRealProjects() {
        CurseForgeClient client = new CurseForgeClient("");
        CurseForgeClient.SearchResult result = client.search(
                "sodium", "1.20.1", LoaderKind.LOADER_KIND_FABRIC, "mod", 5, 0,
                CurseForgeClient.Sort.DOWNLOADS);

        assertTrue(result.totalHits() > 0, "应至少命中一个项目");
        assertFalse(result.projects().isEmpty());
        CurseForgeClient.Project first = result.projects().get(0);
        System.out.println("CurseForge 命中 " + result.totalHits() + " 项，首个："
                + first.title() + "（id=" + first.projectId() + "，下载 "
                + first.downloads() + "）");
        assertFalse(first.projectId().isBlank());
        assertFalse(first.title().isBlank());
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void filesAreFilteredByVersionAndCarrySha1() {
        CurseForgeClient client = new CurseForgeClient("");
        List<CurseForgeClient.File> files =
                client.listFiles("394468", "1.20.1", LoaderKind.LOADER_KIND_FABRIC, 10);

        assertFalse(files.isEmpty(), "Sodium（394468）应有 1.20.1 的 Fabric 文件");
        for (CurseForgeClient.File file : files) {
            assertTrue(file.fileName().endsWith(".jar"), "文件名：" + file.fileName());
            assertEquals(40, file.sha1().length(), "SHA1 必须可校验：" + file.sha1());
            assertTrue(file.url().startsWith("https://"), "下载地址：" + file.url());
        }
        CurseForgeClient.File first = files.get(0);
        System.out.println("最新 1.20.1 文件：" + first.fileName() + "（" + first.size() + " 字节）");
        assertTrue(first.size() > 0);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void sameFileAsModrinth() {
        // 交叉验证：两个源发布的 Sodium 0.5.13 for 1.20.1 必须是同一个 jar
        CurseForgeClient curseForge = new CurseForgeClient("");
        List<CurseForgeClient.File> files =
                curseForge.listFiles("394468", "1.20.1", LoaderKind.LOADER_KIND_FABRIC, 10);
        CurseForgeClient.File target = files.stream()
                .filter(f -> f.fileName().contains("0.5.13"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("找不到 Sodium 0.5.13 for 1.20.1"));

        ModrinthClient modrinth = new ModrinthClient(
                org.dendrite.core.download.MirrorRules.bmclApi());
        List<ModrinthClient.Version> versions =
                modrinth.listVersions("AANobbMI", "1.20.1", LoaderKind.LOADER_KIND_FABRIC, 20);
        String modrinthSha1 = versions.stream()
                .filter(v -> v.versionNumber().contains("0.5.13"))
                .flatMap(v -> v.files().stream())
                .map(ModrinthClient.File::sha1)
                .findFirst()
                .orElseThrow(() -> new AssertionError("Modrinth 上没有 Sodium 0.5.13"));

        assertEquals(modrinthSha1, target.sha1(),
                "两个源的同版本文件 SHA1 应完全一致（说明 CDN 与镜像给的是同一份字节）");
        System.out.println("交叉验证通过：CurseForge 与 Modrinth 的 SHA1 均为 " + modrinthSha1);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
    void mirrorIsReachableAndDistributionAllowed() {
        CurseForgeClient client = new CurseForgeClient("");
        assertTrue(client.reachable(), "免 Key 镜像应当可用");
        assertTrue(client.distributionAllowed("394468"), "Sodium 允许第三方分发");
    }
}
