package org.dendrite.core.content;

import org.dendrite.proto.v1.ContentSource;
import org.dendrite.proto.v1.LoaderKind;

import java.util.ArrayList;
import java.util.List;

/** {@link ContentProvider} 的 Modrinth 适配。 */
public final class ModrinthProvider implements ContentProvider {

    private final ModrinthClient client;

    public ModrinthProvider(ModrinthClient client) {
        this.client = client;
    }

    @Override
    public ContentSource source() {
        return ContentSource.CONTENT_SOURCE_MODRINTH;
    }

    @Override
    public String backendDescription() {
        return "Modrinth（官方 API，镜像备选）";
    }

    @Override
    public boolean reachable() {
        return client.reachable();
    }

    @Override
    public Page search(Query query) {
        ModrinthClient.SearchResult result = client.search(
                query.text(),
                query.gameVersion(),
                query.loader(),
                query.projectType(),
                query.limit(),
                query.offset(),
                indexOf(query.sort()));

        String loaderName = ModrinthClient.modrinthLoader(query.loader());
        List<Item> items = new ArrayList<>(result.projects().size());
        for (ModrinthClient.Project project : result.projects()) {
            // Modrinth 的 facets 已经筛过加载器，这里再做一次展示用的一致性判断：
            // 只在项目明确带了分类且不含目标加载器时标记为不兼容。
            boolean compatible = loaderName == null
                    || project.categories().isEmpty()
                    || project.categories().stream().anyMatch(c -> c.equalsIgnoreCase(loaderName));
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
                    "https://modrinth.com/project/"
                            + (project.slug().isBlank() ? project.projectId() : project.slug()),
                    project.latestVersionId(),
                    compatible));
        }
        return new Page(List.copyOf(items), result.totalHits(), result.offset());
    }

    @Override
    public List<Release> listReleases(String projectId, String gameVersion, LoaderKind loader,
                                     int limit) {
        List<Release> releases = new ArrayList<>();
        for (ModrinthClient.Version version : client.listVersions(
                projectId, gameVersion, loader, limit)) {
            List<Asset> assets = new ArrayList<>(version.files().size());
            for (ModrinthClient.File file : version.files()) {
                assets.add(new Asset(file.fileName(), file.url(), file.size(), file.sha1()));
            }
            List<Dep> deps = new ArrayList<>(version.dependencies().size());
            for (ModrinthClient.Dependency dependency : version.dependencies()) {
                deps.add(new Dep(dependency.projectId(), dependency.versionId(),
                        dependency.required()));
            }
            releases.add(new Release(
                    version.versionId(),
                    version.versionNumber(),
                    version.name(),
                    version.gameVersions(),
                    version.loaders(),
                    version.publishedAtMs(),
                    version.downloads(),
                    List.copyOf(assets),
                    List.copyOf(deps)));
        }
        return List.copyOf(releases);
    }

    @Override
    public boolean allowsDistribution(String projectId) {
        return true; // Modrinth 不提供关闭分发的选项
    }

    /** 协议排序枚举 → Modrinth {@code index} 参数；无映射返回 null（= 相关度）。 */
    public static String indexOf(Sort sort) {
        if (sort == null) {
            return null;
        }
        return switch (sort) {
            case DOWNLOADS -> "downloads";
            case FOLLOWS -> "follows";
            case UPDATED -> "updated";
            case NEWEST -> "newest";
            case RELEVANCE -> null;
        };
    }
}
