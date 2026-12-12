package org.dendrite.core.install;

import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.LoaderVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;

/**
 * 把协议里的「加载器 + MC 版本」路由到具体来源，返回版本列表 + 来源标记 + 不支持原因。
 *
 * <p>从 {@code InstallServiceImpl} 里抽出来是为了让**路由**与**缓存/传输**解耦：
 * 服务层只关心"拿到列表"，路由层只关心"该问谁"。安装器实例在构造时创建一次，
 * 内部走共享 HttpClient（见 {@code SharedHttp}），不再每个请求新建连接池。
 */
public final class LoaderVersionResolver {

    private static final Logger LOG = LoggerFactory.getLogger(LoaderVersionResolver.class);

    /**
     * 一次解析结果。
     *
     * @param versions          版本列表（可能为空）
     * @param unsupportedReason 空 = 正常；非空 = 给用户看的中文原因
     * @param fetchedFrom       来源标记（"fabric"/"bmclapi"/"forge"/"github"/"liteloader" …）
     */
    public record Resolution(List<LoaderVersion> versions, String unsupportedReason,
                             String fetchedFrom) {
        public Resolution {
            versions = versions == null ? List.of() : List.copyOf(versions);
            unsupportedReason = unsupportedReason == null ? "" : unsupportedReason;
            fetchedFrom = fetchedFrom == null ? "" : fetchedFrom;
        }
    }

    private final MetaLoaderInstaller meta;
    private final ForgeInstaller forge;
    private final GitHubReleaseInstaller github;
    private final LiteLoaderInstaller lite;

    public LoaderVersionResolver(GameDirectory game, MirrorRules mirrors,
                                 ResumableDownloader downloader) {
        this.meta = new MetaLoaderInstaller(mirrors, downloader, game);
        this.forge = new ForgeInstaller(mirrors, downloader, game);
        this.github = new GitHubReleaseInstaller(mirrors, downloader, game);
        this.lite = new LiteLoaderInstaller(game);
    }

    /**
     * 解析版本列表。
     *
     * @throws IllegalArgumentException MC 版本为空
     * @throws UnsupportedOperationException 该加载器不支持自动安装（协议层据此回 UNIMPLEMENTED）
     * @throws IOException 网络/解析失败
     */
    public Resolution resolve(LoaderKind kind, String minecraftVersion,
                              boolean includeSnapshots) throws IOException {
        if (minecraftVersion == null || minecraftVersion.isBlank()) {
            throw new IllegalArgumentException("必须提供 minecraft_version");
        }
        String mc = minecraftVersion.trim();

        // 原版没有"加载器版本"这个维度：游戏版本本身就在版本清单里选。
        // 返回空列表 + 明确原因，避免前端把它渲染成「原版 0 个」（用户报告的歧义）。
        if (kind == LoaderKind.LOADER_KIND_VANILLA) {
            return new Resolution(List.of(),
                    "原版不需要加载器版本：直接选上方的游戏版本即可安装。", "");
        }

        // Cleanroom / Forbric：官方在 GitHub Releases 发 installer jar
        GitHubReleaseInstaller.Flavor githubFlavor = GitHubReleaseInstaller.Flavor.of(kind);
        if (githubFlavor != null) {
            var versions = github.listLoaderVersions(githubFlavor, mc);
            return new Resolution(versions, versions.isEmpty()
                    ? "该来源没有可安装的 " + githubFlavor.displayName()
                            + " 发行版（GitHub Releases 为空、不可达，或资产没有 sha256）"
                    : "", "github");
        }
        // Morrow：官方没有 installer，发行物在 Windows 上跑不起来 → 如实说明，不假装能装
        if (kind == LoaderKind.LOADER_KIND_MORROW) {
            return new Resolution(List.of(), unsupportedReason(kind), "");
        }
        // LiteLoader：官方只有 versions.json + 一个 jar，版本 JSON 由我们拼
        if (LiteLoaderInstaller.handles(LoaderCatalog.idOf(kind))) {
            return resolveLiteLoader(mc);
        }
        // Forge / NeoForge：版本清单来自各自 maven
        ForgeInstaller.Flavor forgeFlavor = ForgeInstaller.Flavor.of(kind);
        if (forgeFlavor != null) {
            var versions = forge.listLoaderVersions(forgeFlavor, mc, true);
            return new Resolution(versions, versions.isEmpty()
                    ? "该 Minecraft 版本没有可用的 " + forgeFlavor.displayName() + " 版本" : "",
                    forgeFlavor == ForgeInstaller.Flavor.FORGE ? "forge" : "neoforge");
        }
        // Fabric / Quilt / Legacy Fabric：元数据接口
        MetaLoaderInstaller.Flavor metaFlavor = MetaLoaderInstaller.Flavor.of(kind);
        if (metaFlavor == null) {
            throw new UnsupportedOperationException(unsupportedReason(kind));
        }
        // 加载器版本**一律返回全集**（不按稳定版过滤）：Forge/NeoForge 元数据没有 stable 字段、
        // Quilt 只能靠版本号猜，过滤错了表现就是"版本数量明显不足，有时一个都没有"。
        // 不稳定构建在 note 里标注，由用户自己选，而不是替他藏起来。
        MetaLoaderInstaller.LoaderVersionList list =
                meta.fetchLoaderVersionList(metaFlavor, mc, true, MirrorRules.Mode.PREFER_MIRROR);
        return new Resolution(list.versions(), list.versions().isEmpty()
                ? "该 Minecraft 版本没有可用的 " + metaFlavor.displayName() + " Loader" : "",
                sourceLabel(list.sourceUrl()));
    }

    private Resolution resolveLiteLoader(String minecraftVersion) throws IOException {
        try {
            var options = lite.listOptions(minecraftVersion);
            List<LoaderVersion> versions = new ArrayList<>(options.size());
            for (int index = 0; index < options.size(); index++) {
                var option = options.get(index);
                versions.add(LoaderVersion.newBuilder()
                        .setVersion(option.version())
                        .setNote(option.build())
                        .setIsLatest(index == 0)
                        .build());
            }
            return new Resolution(versions, options.isEmpty()
                    ? "该 Minecraft 版本没有 LiteLoader（它已停更，只覆盖 1.5.2～1.12.2）" : "",
                    "liteloader");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("获取 LiteLoader 版本列表被中断", e);
        }
    }

    /** 把"为什么这个加载器还不能自动安装"讲清楚，而不是笼统的 UNIMPLEMENTED。 */
    public static String unsupportedReason(LoaderKind kind) {
        LoaderCatalog.Descriptor descriptor = LoaderCatalog.byKind(kind);
        if (descriptor == null) {
            return "未收录该加载器：" + kind.name();
        }
        StringBuilder reason = new StringBuilder("「")
                .append(descriptor.displayName())
                .append("」暂不支持自动安装。安装方式：")
                .append(descriptor.installNotes());
        if (!descriptor.caveats().isEmpty()) {
            reason.append(" 已知限制：").append(String.join("；", descriptor.caveats()));
        }
        return reason.toString();
    }

    /**
     * 由实际命中的 URL 推出展示用来源标记。
     *
     * <p>镜像命中记为 {@code bmclapi}（和原版清单口径一致），否则用主机名
     * （{@code meta.fabricmc.net} 这类），前端/日志都能一眼看懂。
     */
    static String sourceLabel(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        try {
            String host = URI.create(url).getHost();
            if (host == null) {
                return "";
            }
            if (host.contains("bangbang93")) {
                return "bmclapi";
            }
            LOG.debug("加载器清单来源：{}", host);
            return host;
        } catch (RuntimeException e) {
            return "";
        }
    }
}
