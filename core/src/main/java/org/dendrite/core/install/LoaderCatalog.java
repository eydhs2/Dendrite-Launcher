package org.dendrite.core.install;

import org.dendrite.proto.v1.LoaderCategory;
import org.dendrite.proto.v1.LoaderKind;

import java.util.List;

/**
 * 启动器收录的加载器目录。
 *
 * <p>把「支持哪些加载器」集中成一份数据表，而不是散落在安装分支里的 if-else：
 * <ul>
 *   <li>UI 可以直接列出全部加载器并显示「已支持 / 待支持」；</li>
 *   <li>每款加载器的安装方式（元数据 / 官方安装器 / 跨加载器 / 原生）显式标注，
 *       避免用户点了之后才收到 UNIMPLEMENTED；</li>
 *   <li>已知坑写在 {@code caveats} 里，能被前端直接展示。</li>
 * </ul>
 *
 * <p>Forbric 与 Morrow 的资料来自其官方仓库：
 * <ul>
 *   <li>Forbric — <a href="https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader">Ray-T-r/Minecraft-Forbric-mod-loader</a></li>
 *   <li>Morrow — <a href="https://github.com/MorrowMC/Morrow">MorrowMC/Morrow</a></li>
 * </ul>
 */
public final class LoaderCatalog {

    /**
     * 一条加载器记录。
     *
     * @param kind        协议枚举
     * @param id          短标识（规则、前端都用它）
     * @param displayName 展示名
     * @param category    安装方式分类
     * @param officialUrl 官方站点
     * @param installNotes 中文安装说明
     * @param implemented 本启动器是否已实现自动安装
     * @param caveats     已知限制
     */
    public record Descriptor(
            LoaderKind kind,
            String id,
            String displayName,
            LoaderCategory category,
            String officialUrl,
            String installNotes,
            boolean implemented,
            List<String> caveats) {
    }

    private static final List<Descriptor> LOADERS = List.of(
            new Descriptor(LoaderKind.LOADER_KIND_VANILLA, "vanilla", "Minecraft",
                    LoaderCategory.LOADER_CATEGORY_META_API, "https://www.minecraft.net",
                    "从 Mojang 官方 manifest 全自动安装 client + libraries + assets。",
                    true, List.of()),

            new Descriptor(LoaderKind.LOADER_KIND_FABRIC, "fabric", "Fabric",
                    LoaderCategory.LOADER_CATEGORY_META_API, "https://fabricmc.net",
                    "从 meta.fabricmc.net 拉取 loader 版本与 profile，全自动安装。",
                    true, List.of()),

            new Descriptor(LoaderKind.LOADER_KIND_QUILT, "quilt", "Quilt",
                    LoaderCategory.LOADER_CATEGORY_META_API, "https://quiltmc.org",
                    "从 meta.quiltmc.org 拉取 loader 版本与 profile；流程与 Fabric 同构（连库校验都读 maven 的 .sha1 旁文件补齐）。",
                    true, List.of()),
            new Descriptor(LoaderKind.LOADER_KIND_FORGE, "forge", "Forge",
                    LoaderCategory.LOADER_CATEGORY_EXTERNAL_INSTALLER,
                    "https://files.minecraftforge.net",
                    "下载官方 installer（maven.minecraftforge.net）并以 --installClient 无头运行；"
                            + "由它自己下库、打补丁、写 versions/<id>/<id>.json。",
                    true, List.of(
                            "要求目标目录里已有原版游戏与原版版本 JSON",
                            "安装器需要写入 launcher_profiles.json（由启动器自动补齐）")),

            new Descriptor(LoaderKind.LOADER_KIND_NEOFORGE, "neoforge", "NeoForge",
                    LoaderCategory.LOADER_CATEGORY_META_API, "https://neoforged.net",
                    "与 Forge 同一条路径：下载 neoforge-<ver>-installer.jar 并以 --installClient 无头运行。"
                            + "版本号与 MC 版本有固定映射（1.21.1 → 21.1.x）。",
                    true, List.of("NeoForge 21.x 要求 Java 21；启动器会按目标 MC 版本挑 Java")))

            // ---- 已裁剪（用户要求只保留主流加载器）----
            // Legacy Fabric / LiteLoader / OptiFine / Cleanroom / Forbric / Morrow 的自动安装入口已移除；
            // 它们仍由 InstanceLoaderDetector 识别（已装版本照常显示/启动），但不再出现在安装选择器里。
            // 需要恢复时：从 git 历史取回对应 Descriptor 并加回本列表即可。
    ;

    private LoaderCatalog() {
    }

    /** 全部收录的加载器。 */
    public static List<Descriptor> all() {
        return LOADERS;
    }

    /** 按短标识查找。 */
    public static Descriptor byId(String id) {
        if (id == null) {
            return null;
        }
        for (Descriptor descriptor : LOADERS) {
            if (descriptor.id().equalsIgnoreCase(id)) {
                return descriptor;
            }
        }
        return null;
    }

    /** 按协议枚举查找。 */
    public static Descriptor byKind(LoaderKind kind) {
        for (Descriptor descriptor : LOADERS) {
            if (descriptor.kind() == kind) {
                return descriptor;
            }
        }
        return null;
    }

    /**
     * 按协议枚举取短 id（缓存键、规则匹配都用它）。
     *
     * <p>没有收录的枚举值返回稳定的兜底名（小写、去掉 {@code loader_kind_} 前缀），
     * 这样缓存文件名不会因为"未收录"而漂移。
     *
     * @param kind 协议枚举
     * @return 形如 {@code fabric} / {@code neoforge}；{@code null} 返回空串
     */
    public static String idOf(LoaderKind kind) {
        if (kind == null) {
            return "";
        }
        Descriptor descriptor = byKind(kind);
        if (descriptor != null) {
            return descriptor.id();
        }
        return kind.name().toLowerCase(java.util.Locale.ROOT).replace("loader_kind_", "");
    }

    /** 已实现自动安装的加载器。 */
    public static List<Descriptor> implemented() {
        return LOADERS.stream().filter(Descriptor::implemented).toList();
    }
}
