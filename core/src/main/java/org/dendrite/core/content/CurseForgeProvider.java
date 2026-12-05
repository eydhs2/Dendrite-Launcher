package org.dendrite.core.content;

import org.dendrite.proto.v1.ContentSource;
import org.dendrite.proto.v1.LoaderKind;

import java.util.ArrayList;
import java.util.List;

/**
 * {@link ContentProvider} 的 CurseForge 适配。
 *
 * <p>两处与 Modrinth 的本质差异：
 * <ol>
 *   <li><b>版本 = 文件</b>：CurseForge 没有"一个版本多个文件"的概念，
 *       `version_id` 直接用 fileId，一个 Release 只含一个 Asset。</li>
 *   <li><b>文件列表必须重新查</b>：搜索结果里的 {@code latestFiles} 不按
 *       MC 版本/加载器过滤，直接拿去装会装错版本，所以这里总是走 `/mods/{id}/files`。</li>
 * </ol>
 */
public final class CurseForgeProvider implements ContentProvider {

    private final CurseForgeClient client;

    public CurseForgeProvider(CurseForgeClient client) {
        this.client = client;
    }

    @Override
    public ContentSource source() {
        return ContentSource.CONTENT_SOURCE_CURSEFORGE;
    }

    @Override
    public String backendDescription() {
        return "CurseForge · " + client.backendDescription();
    }

    @Override
    public boolean reachable() {
        return client.reachable();
    }

    @Override
    public Page search(Query query) {
        CurseForgeClient.SearchResult result = client.search(
                query.text(),
                query.gameVersion(),
                query.loader(),
                query.projectType(),
                query.limit(),
                query.offset(),
                sortOf(query.sort()));

        int loaderType = CurseForgeClient.modLoaderType(query.loader());
        List<Item> items = new ArrayList<>(result.projects().size());
        for (CurseForgeClient.Project project : result.projects()) {
            // CurseForge 的搜索已经按 modLoaderType 过滤过项目，能出现在结果里就说明
            // 至少有一个匹配该加载器的文件；这里只在加载器无编号（跨加载器/原版）时放行。
            boolean compatible = loaderType == 0 || !project.categories().isEmpty();
            items.add(new Item(
                    project.projectId(),
                    project.slug(),
                    project.title(),
                    project.description(),
                    project.iconUrl(),
                    project.downloads(),
                    project.follows(),
                    project.categories(),
                    project.license(),
                    project.projectUrl().isBlank()
                            ? "https://www.curseforge.com/minecraft/mc-mods/" + project.slug()
                            : project.projectUrl(),
                    project.latestVersionId(),
                    compatible));
        }
        return new Page(List.copyOf(items), result.totalHits(), result.offset());
    }

    @Override
    public List<Release> listReleases(String projectId, String gameVersion, LoaderKind loader,
                                     int limit) {
        List<Release> releases = new ArrayList<>();
        for (CurseForgeClient.File file : client.listFiles(projectId, gameVersion, loader, limit)) {
            List<String> loaders = new ArrayList<>();
            List<String> gameVersions = new ArrayList<>();
            for (String tag : file.gameVersions()) {
                if (CurseForgeClient.fromLoaderName(tag) != LoaderKind.LOADER_KIND_UNSPECIFIED) {
                    loaders.add(tag.toLowerCase(java.util.Locale.ROOT));
                } else {
                    gameVersions.add(tag);
                }
            }

            List<Dep> deps = new ArrayList<>();
            for (CurseForgeClient.Dependency dependency : file.dependencies()) {
                deps.add(new Dep(dependency.projectId(), "", dependency.required()));
            }

            releases.add(new Release(
                    file.fileId(),
                    // CurseForge 没有独立的 version_number，用文件名做展示号（HMCL 也是这么显示的）
                    file.fileName(),
                    file.displayName().isBlank() ? file.fileName() : file.displayName(),
                    List.copyOf(gameVersions),
                    List.copyOf(loaders),
                    // 接口不返回发布时间戳（只有 ISO 字符串），这里不猜
                    0L,
                    0L,
                    List.of(new Asset(file.fileName(), file.url(), file.size(), file.sha1())),
                    List.copyOf(deps)));
        }
        return List.copyOf(releases);
    }

    @Override
    public boolean allowsDistribution(String projectId) {
        return client.distributionAllowed(projectId);
    }

    public static CurseForgeClient.Sort sortOf(Sort sort) {
        if (sort == null) {
            return CurseForgeClient.Sort.POPULARITY;
        }
        return switch (sort) {
            case DOWNLOADS -> CurseForgeClient.Sort.DOWNLOADS;
            case UPDATED, NEWEST -> CurseForgeClient.Sort.UPDATED;
            case FOLLOWS, RELEVANCE -> CurseForgeClient.Sort.POPULARITY;
        };
    }
}
