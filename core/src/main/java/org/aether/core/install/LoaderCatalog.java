package org.aether.core.install;

import org.aether.proto.v1.LoaderCategory;
import org.aether.proto.v1.LoaderKind;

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
            new Descriptor(LoaderKind.LOADER_KIND_VANILLA, "vanilla", "原版",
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

            new Descriptor(LoaderKind.LOADER_KIND_LEGACY_FABRIC, "legacyfabric", "Legacy Fabric",
                    LoaderCategory.LOADER_CATEGORY_META_API, "https://legacyfabric.net",
                    "面向 1.8.9 等老版本的 Fabric 分支。",
                    false, List.of("仅支持较老的 Minecraft 版本")),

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
                    true, List.of("NeoForge 21.x 要求 Java 21；启动器会按目标 MC 版本挑 Java")),

            new Descriptor(LoaderKind.LOADER_KIND_LITELOADER, "liteloader", "LiteLoader",
                    LoaderCategory.LOADER_CATEGORY_EXTERNAL_INSTALLER, "http://www.liteloader.com",
                    "安装器已实现（读官方 versions.json → 下载 jar → 生成继承原版的版本 JSON），"
                            + "但 2026-11 实测官方已不可用：镜像要么 502，要么字节与清单 md5 不一致，"
                            + "因此默认**不允许**自动安装。",
                    false, List.of(
                            "已停止维护，官方清单只覆盖 1.5.2～1.12.2",
                            "实测 liteloader-1.10.2.jar 官方镜像 md5 为 d9c3f8d0…，清单写的是 8a7c21f3…；"
                                    + "其余版本 dl.liteloader.com / repo.mumfrey.com 均 404/502",
                            "本启动器不接受校验对不上的下载，所以自动安装暂时禁用；"
                                    + "镜像恢复后把 implemented 改回 true 即可")),

            new Descriptor(LoaderKind.LOADER_KIND_OPTIFINE, "optifine", "OptiFine（作为 mod）",
                    LoaderCategory.LOADER_CATEGORY_CROSS_LOADER, "https://optifine.net",
                    "**不再作为加载器安装**：OptiFine 现在按普通 mod 使用——"
                            + "Forge 实例把 OptiFine 的 jar 放进 mods/ 即可；"
                            + "Fabric 实例需要额外的 OptiFabric。",
                    false, List.of(
                            "版权原因：官方禁止第三方直链，启动器不代下、不代装",
                            "与部分优化/渲染类模组（Sodium、Iris、Embeddium 等）不兼容",
                            "同一个实例不要同时放多个版本的 OptiFine")),

            new Descriptor(LoaderKind.LOADER_KIND_CLEANROOM, "cleanroom", "Cleanroom",
                    LoaderCategory.LOADER_CATEGORY_META_API, "https://github.com/CleanroomMC",
                    "基于 Forge 1.12.2 的现代化重构分支。",
                    false, List.of("生态较小，仅 1.12.2")),

            // ---- 特殊加载器 ----

            new Descriptor(LoaderKind.LOADER_KIND_FORBRIC, "forbric", "Forbric",
                    LoaderCategory.LOADER_CATEGORY_CROSS_LOADER,
                    "https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader",
                    "跨加载器：一个实例里同时运行 Fabric / Forge / NeoForge 三种 mod。"
                            + "发行版以 GitHub Releases 提供（forbric-kernel-installer-<ver>.jar），"
                            + "它本身是加载器而非 mod，由官方 install jar 生成 "
                            + "「<MC版本>-forbric」版本目录。",
                    false, List.of(
                            "版本目录会被刻意标记为 Fabric 版本，以便启动器的自动装 mod 功能正常",
                            "三种 mod 放进**同一个** mods 文件夹；同一 mod 的多个加载器版本只运行其中一个，"
                                    + "选择结果记录在 mods 旁的 forbric-mods.txt",
                            "已知 bug：NeoForge 版 Sodium 在缺少 Fabric API 时会启动即崩",
                            "Forbric 会放宽 mixin 的 required 约束，因此仍出现 mixin 报错说明该 mod 自己设了 require")),

            new Descriptor(LoaderKind.LOADER_KIND_MORROW, "morrow", "Morrow",
                    LoaderCategory.LOADER_CATEGORY_NATIVE,
                    "https://github.com/MorrowMC/Morrow",
                    "Rust 原生加载器：mod 用 Rust 编写并编译为原生代码，"
                            + "经 Panama FFI + Java Agent + Mixin 接入游戏，mod 以 .mor 包分发。",
                    false, List.of(
                            "需要 JDK 21+（Panama FFM 是 Java 21 正式特性）",
                            "通常需要 --enable-native-access=ALL-UNNAMED 才能消除受限方法告警/失败",
                            ".mor 包按操作系统与架构分发，装错平台的包会加载失败",
                            "单个 mod 的 Rust panic 会被隔离，不会拖垮游戏，但该 mod 功能失效")))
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

    /** 已实现自动安装的加载器。 */
    public static List<Descriptor> implemented() {
        return LOADERS.stream().filter(Descriptor::implemented).toList();
    }
}
