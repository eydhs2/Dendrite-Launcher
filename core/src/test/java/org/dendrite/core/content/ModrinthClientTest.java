package org.dendrite.core.content;

import org.dendrite.core.download.MirrorRules;
import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Modrinth 真实网络冒烟测试。
 *
 * <p>默认**不执行**（避免 CI 依赖外网）。手动运行：
 * <pre>
 * PowerShell:  $env:DENDRITE_SMOKE="true"; ./gradlew.bat :core:test --tests "*ModrinthClientTest*"
 * </pre>
 *
 * <p>存在的意义：JSON 解析是最容易悄悄写错、又不影响编译的部分，
 * 只有打真实 API 才能发现字段错位。
 */
@EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
class ModrinthClientTest {

    private final ModrinthClient client = new ModrinthClient(MirrorRules.bmclApi());

    @Test
    void searchReturnsRealProjects() {
        ModrinthClient.SearchResult result =
                client.search("sodium", "1.20.1", LoaderKind.LOADER_KIND_FABRIC, "mod", 5, 0);

        assertTrue(result.totalHits() > 0, "应至少命中一个项目");
        assertFalse(result.projects().isEmpty());

        ModrinthClient.Project first = result.projects().get(0);
        System.out.println("搜索命中：" + result.totalHits() + "，首个：" + first.title()
                + " (" + first.slug() + ")，下载 " + first.downloads());
        assertFalse(first.projectId().isBlank(), "项目 ID 不能为空");
        assertFalse(first.title().isBlank(), "标题不能为空");
        assertFalse(first.slug().isBlank());
        assertTrue(first.downloads() >= 0);
    }

    @Test
    void loaderFacetActuallyFilters() {
        ModrinthClient.SearchResult fabric =
                client.search("sodium", "1.20.1", LoaderKind.LOADER_KIND_FABRIC, "mod", 10, 0);
        ModrinthClient.SearchResult forge =
                client.search("sodium", "1.20.1", LoaderKind.LOADER_KIND_FORGE, "mod", 10, 0);

        assertFalse(fabric.projects().isEmpty(), "Fabric 下应有结果");
        // Forge 下不该出现纯 Fabric 项目（Sodium 本体只在 Fabric 上）
        List<String> forgeSlugs = forge.projects().stream().map(ModrinthClient.Project::slug).toList();
        assertFalse(forgeSlugs.contains("sodium"),
                "Forge 筛选下不应出现 sodium，说明 facets 没生效：" + forgeSlugs);
    }

    @Test
    void listVersionsCarriesFilesAndHashes() {
        List<ModrinthClient.Version> versions =
                client.listVersions("AANobbMI", "1.20.1", LoaderKind.LOADER_KIND_FABRIC, 5);

        assertFalse(versions.isEmpty(), "Sodium (AANobbMI) 应有 1.20.1 的 Fabric 版本");
        ModrinthClient.Version first = versions.get(0);
        System.out.println("版本：" + first.versionNumber() + " / " + first.name()
                + "，文件 " + first.files().size() + " 个");

        assertFalse(first.versionId().isBlank());
        assertFalse(first.files().isEmpty(), "必须带可下载文件");

        ModrinthClient.File primary = first.files().stream()
                .filter(ModrinthClient.File::primary)
                .findFirst()
                .orElse(first.files().get(0));
        assertTrue(primary.url().startsWith("https://"), "下载地址必须是 https");
        assertTrue(primary.fileName().endsWith(".jar"), "模组文件应为 .jar：" + primary.fileName());
        assertEquals(40, primary.sha1().length(), "SHA1 必须是 40 位，否则无法校验");
        assertTrue(primary.size() > 0);
    }

    @Test
    void projectLookupBySlugWorks() {
        ModrinthClient.Project project = client.project("sodium");
        assertNotNull(project);
        assertEquals("sodium", project.slug());
        assertFalse(project.title().isBlank());
        assertFalse(project.categories().isEmpty(), "应带分类（加载器筛选依赖它）");
    }

    @Test
    void crossLoaderKindsSkipTheLoaderFacet() {
        // Forbric/Morrow 没有对应分类：应退化为"不按加载器过滤"，仍能搜到结果
        ModrinthClient.SearchResult result =
                client.search("sodium", "1.20.1", LoaderKind.LOADER_KIND_FORBRIC, "mod", 5, 0);
        assertFalse(result.projects().isEmpty(),
                "跨加载器（Forbric）不应因为 facet 被筛成空结果");
    }

    @Test
    void mappingStaysConsistentWithProtocol() {
        assertNull(ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_MORROW));
        assertEquals(LoaderKind.LOADER_KIND_FABRIC,
                ModrinthClient.fromModrinthLoader(ModrinthClient.modrinthLoader(
                        LoaderKind.LOADER_KIND_FABRIC)));
    }
}
