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
                    "Fabric 的老版本分支，元数据在 meta.legacyfabric.net/v2（与 meta.fabricmc.net 同构）："
                            + "列 loader 版本 → 取 profile JSON → 按 maven 坐标下库并校验 SHA1 → "
                            + "写 versions/legacyfabric-fabric-loader-<ver>-<mc>/。",
                    true, List.of(
                            "只覆盖老版本：官方 meta 实测 76 个游戏版本（1.3 ～ 1.13.2），1.14+ 请用 Fabric",
                            "版本目录名前缀 legacyfabric-：它的 profile id 与 Fabric 同名"
                                    + "（fabric-loader-<ver>-<mc>），不加前缀会互相覆盖",
                            "intermediary 来自 maven.legacyfabric.net；早期条目没带 SHA1 时读 maven 的 .sha1 旁文件",
                            "老版本的 LWJGL 是 Legacy Fabric 自己打的补丁（org.lwjgl.lwjgl:*:2.9.4+legacyfabric.x）："
                                    + "安装会把当前平台的 natives classifier 下到 libraries/，"
                                    + "但原生库解压目录仍取原版版本；遇到 LWJGL 原生库报错请先确认原版能正常启动")),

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
                    "读官方 versions.json → 下载官方 jar 到标准库路径并用清单 md5 校验 → "
                            + "手写继承原版的版本 JSON（launchwrapper + --tweakClass）。",
                    true, List.of(
                            "已停止维护，官方清单只覆盖 1.5.2～1.12.2",
                            "可用下载路径是 dl.liteloader.com/versions/…：2026-11 实测 1.10.2 / 1.12 / "
                                    + "1.12.2 / 1.7.10 的 jar md5 与官方清单完全一致；"
                                    + "repo.mumfrey.com 两个路径均 404",
                            "dl.liteloader.com/repo/ 上的同名 jar 是另一份文件（1.10.2 实测 md5 d9c3f8d0… "
                                    + "vs 清单 8a7c21f3…），已排到候选末尾，校验不符一律拒绝",
                            "只有 SNAPSHOT 的版本（如 1.8.9）镜像字节与清单 md5 不符，安装会被拒绝；"
                                    + "遇到请换 1.12.2 这类有 RELEASE 构建的版本")),


            new Descriptor(LoaderKind.LOADER_KIND_OPTIFINE, "optifine", "OptiFine（作为 mod）",
                    LoaderCategory.LOADER_CATEGORY_CROSS_LOADER, "https://optifine.net",
                    "**不代下、不代装**：OptiFine 官方禁止第三方直链，我们只把它当普通 mod。"
                            + "自己从 optifine.net/downloads 下载对应版本的 jar，然后："
                            + "Forge 实例直接放进实例的 mods/；"
                            + "Fabric / Quilt 实例要额外装 OptiFabric（放同一个 mods/），再放 OptiFine 本体。",
                    false, List.of(
                            "版权原因：官方禁止第三方直链，启动器不代下、不代装，只给手动步骤",
                            "Forge 实例：OptiFine_<MC>_<build>.jar 丢进 mods/ 即可（不要用 installer 的"
                                    + "「Extract」产物再手工改版本 JSON）",
                            "Fabric / Quilt 实例：必须同时装 OptiFabric（版本要与 OptiFine、MC 都对上），"
                                    + "否则 OptiFine 不会生效甚至直接崩",
                            "与部分优化/渲染类模组（Sodium、Iris、Embeddium 等）不兼容；同一个实例不要放多个版本")),

            new Descriptor(LoaderKind.LOADER_KIND_CLEANROOM, "cleanroom", "Cleanroom",
                    LoaderCategory.LOADER_CATEGORY_EXTERNAL_INSTALLER, "https://github.com/CleanroomMC",
                    "1.12.2 Forge 的现代化重构分支，官方提供 Forge 式 installer："
                            + "下载 GitHub Releases 的 cleanroom-<ver>-installer.jar（按 API 的 sha256 校验）→ "
                            + "无头运行 `client --dir <游戏目录> --yes`，由它自己下库并写 "
                            + "versions/Cleanroom-<ver>/Cleanroom-<ver>.json。",
                    true, List.of(
                            "只支持 Minecraft 1.12.2（install_profile.json 的 minecraft 字段恒为 1.12.2）",
                            "运行时要求 Java 25（发行版 version.json 的 javaVersion.majorVersion=25），"
                                    + "启动前请给这个版本单独指定 Java 25",
                            "库来自 maven.cleanroommc.com（实测 307 重定向到 nexus.jsdu.cn 镜像）",
                            "安装器会顺带写 launcher_profiles.json（启动器会预先补好这个前置文件）")),

            // ---- 特殊加载器 ----

            new Descriptor(LoaderKind.LOADER_KIND_FORBRIC, "forbric", "Forbric",
                    LoaderCategory.LOADER_CATEGORY_CROSS_LOADER,
                    "https://github.com/Ray-T-r/Minecraft-Forbric-mod-loader",
                    "跨加载器：一个实例里同时运行 Fabric / Forge / NeoForge 三种 mod。"
                            + "发行版以 GitHub Releases 提供（forbric-kernel-installer-<ver>.jar，"
                            + "按 API 的 sha256 校验），无头运行 `--dir <游戏目录>`，"
                            + "由它下载并组装游戏、写出「<MC版本>-forbric」版本目录。",
                    true, List.of(
                            "版本目录会被刻意标记为 Fabric 版本，以便启动器的自动装 mod 功能正常",
                            "基础 MC 版本由 installer 自己钉（0.3.1-beta2 的 Pins：mc=26.2 / "
                                    + "forge=26.2-65.0.1 / neoforge=26.2.0.88）；启动器**不传 --mc**，"
                                    + "装完按实际产物回报，请求的版本对不上会给出警告",
                            "首次安装要下载 Forge/NeoForge 并合并游戏 jar：磁盘峰值约 730MB、"
                                    + "保留约 190MB，耗时可达十几分钟；构建 JVM 需要 Java 21+",
                            "三种 mod 放进**同一个** mods 文件夹；同一 mod 的多个加载器版本只运行其中一个，"
                                    + "选择结果记录在 mods 旁的 forbric-mods.txt",
                            "已知 bug：NeoForge 版 Sodium 在缺少 Fabric API 时会启动即崩",
                            "Forbric 会放宽 mixin 的 required 约束，因此仍出现 mixin 报错说明该 mod 自己设了 require")),

            new Descriptor(LoaderKind.LOADER_KIND_MORROW, "morrow", "Morrow",
                    LoaderCategory.LOADER_CATEGORY_NATIVE,
                    "https://github.com/MorrowMC/Morrow",
                    "Rust 原生加载器：mod 用 Rust 编写并编译为原生代码，"
                            + "经 Panama FFI + Java Agent + Mixin 接入游戏，mod 以 .mor 包分发。"
                            + "★ 目前**不做自动安装**：官方没有 installer，发行物里的 client jar 在 Windows 上跑不起来"
                            + "（原因见右侧限制），只能按手动步骤装。",
                    false, List.of(
                            "官方没有 installer，也没有「版本 JSON」契约；发行物只有 "
                                    + "morrow-client-<MC>-<ver>.jar（Java Agent，Premain-Class "
                                    + "com.morrow.agent.MorrowAgentClient）与 morrow-server-…jar",
                            "2026-11 实测：client jar 内 natives 只有 natives/linux-x86_64/libmorrow_runtime.so，"
                                    + "没有 Windows 的 morrow_runtime.dll；NativeLibraryLoader 找不到原生库会直接抛"
                                    + "「Cannot find … Build it first: cargo build --release」",
                            "所以 Windows 上要么自己用 Rust 工具链 cargo build --release 出 DLL 并加 "
                                    + "-Dmorrow.native.dir=<path>，要么等官方发 Windows natives；"
                                    + "在此之前自动安装只会得到一个装完就崩的实例",
                            "手动步骤（Windows）：1) 装 JDK 21+；2) 下 morrow-client-1.20.1-<ver>.jar；"
                                    + "3) 自己构建 morrow_runtime.dll；4) 在实例 JVM 参数里加 "
                                    + "-javaagent:<jar 路径>、--enable-native-access=ALL-UNNAMED 与 "
                                    + "-Dmorrow.native.dir=<dll 所在目录>；5) .mor 包放进 mods/",
                            "通常需要 --enable-native-access=ALL-UNNAMED 才能消除受限方法告警/失败",
                            ".mor 包按操作系统与架构分发，装错平台的包会加载失败；官方只验证过 1.20.1",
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
