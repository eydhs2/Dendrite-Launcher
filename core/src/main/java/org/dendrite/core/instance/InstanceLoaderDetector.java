package org.dendrite.core.instance;

import org.dendrite.proto.v1.LoaderKind;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 加载器识别：{@code inheritsFrom} 链 + {@code libraries} 坐标 + {@code mainClass} 三重判定。
 *
 * <p>只参考 HMCL 的识别结论与信息架构（它最终显示哪种加载器 / 图标），
 * 判定规则与代码均为本项目自研，覆盖：
 * Vanilla / Fabric / Quilt / Forge / NeoForge / LiteLoader / OptiFine（组件）/
 * LegacyFabric / Cleanroom / Forbric / Morrow。
 *
 * <p>为什么需要三重判定：
 * <ul>
 *   <li>{@code libraries} 最可靠——加载器必然把自己注册成库依赖；</li>
 *   <li>目录名是玩家/安装器起的，可能被改过，但命名规范时能给出精确版本号；</li>
 *   <li>{@code mainClass} 是最后兜底：KnotClient / LiteLoaderTweaker 这类主类只属于一家。</li>
 * </ul>
 * 三者都识别不出时返回 {@link LoaderKind#LOADER_KIND_VANILLA}，并保留原始 mainClass 供诊断。
 */
public final class InstanceLoaderDetector {

    /** 版本目录名里常见的「MC 版本号」前缀，例如 1.20.1 / 1.7.10。 */
    private static final Pattern GAME_VERSION_PATTERN = Pattern.compile("(\\d+\\.\\d+(?:\\.\\d+)?)");

    /**
     * 识别结果。
     *
     * @param loader        加载器类型；识别不出为 VANILLA
     * @param loaderVersion 加载器版本；空 = 无法判定（UI 只显示加载器名）
     * @param gameVersion   原版游戏版本号；空 = 无法判定
     * @param mainClass     清单里的主类（诊断用；可能为空）
     * @param hasOptifine   是否含 OptiFine 组件（作为组件时加载器仍可能是 Forge/Fabric）
     * @param evidence      命中的证据（日志/诊断用，不跨协议传输）
     */
    public record Detection(
            LoaderKind loader,
            String loaderVersion,
            String gameVersion,
            String mainClass,
            boolean hasOptifine,
            String evidence) {

        public Detection {
            loader = loader == null ? LoaderKind.LOADER_KIND_VANILLA : loader;
            loaderVersion = loaderVersion == null ? "" : loaderVersion.trim();
            gameVersion = gameVersion == null ? "" : gameVersion.trim();
            mainClass = mainClass == null ? "" : mainClass.trim();
            evidence = evidence == null ? "" : evidence;
        }
    }

    private InstanceLoaderDetector() {
    }

    /** 按整条版本链识别（叶子在前、根在后）。 */
    public static Detection detect(String dirId, VersionManifestLocator.Chain chain) {
        List<VersionManifestLocator.ChainEntry> entries = chain.entries();
        LibrarySignals libs = librarySignals(entries);
        String mainClass = firstMainClass(entries);
        String patchSignal = patchSignal(entries);
        boolean optifineTweaker = entries.stream()
                .anyMatch(entry -> entry.summary().optifineTweaker());

        IdSignal id = idSignal(dirId);
        String gameVersion = gameVersion(chain, id, dirId);
        boolean hasOptifine = libs.optifine || id.optifine || optifineTweaker
                || patchSignal.contains("optifine");

        LoaderChoice choice = chooseLoader(libs, id, mainClass, patchSignal);
        String loaderVersion = normalizeLoaderVersion(choice.loader(),
                !choice.version().isEmpty() ? choice.version() : id.loaderVersion(),
                gameVersion);
        return new Detection(choice.loader(), loaderVersion, gameVersion, mainClass,
                hasOptifine || choice.loader() == LoaderKind.LOADER_KIND_OPTIFINE,
                choice.evidence());
    }

    /**
     * 只按版本 ID 识别（磁盘上找不到目录时的兜底，保持旧行为：
     * {@code fabric-loader-0.19.5-1.20.1} → Fabric 0.19.5 / MC 1.20.1）。
     */
    public static Detection detectFromVersionId(String versionId) {
        IdSignal signal = idSignal(versionId);
        String extracted = extractGameVersion(versionId);
        String gameVersion = !signal.gameVersionHint().isEmpty() ? signal.gameVersionHint()
                : !extracted.isEmpty() ? extracted : (versionId == null ? "" : versionId);
        return new Detection(
                signal.loader() == null ? LoaderKind.LOADER_KIND_VANILLA : signal.loader(),
                signal.loaderVersion(),
                gameVersion,
                "",
                signal.optifine(),
                signal.loader() == null ? "" : "id=" + versionId);
    }

    /**
     * 归一化加载器版本号。Forge 的 Maven 版本形如 {@code 1.20.1-47.2.0}（MC 版本 + 加载器版本），
     * 界面上只应该显示加载器自己的 {@code 47.2.0}。
     */
    private static String normalizeLoaderVersion(LoaderKind loader, String version,
                                                 String gameVersion) {
        String result = version == null ? "" : version.trim();
        if (loader == LoaderKind.LOADER_KIND_FORGE
                && !result.isEmpty() && !gameVersion.isEmpty()
                && result.startsWith(gameVersion + "-")) {
            return result.substring(gameVersion.length() + 1);
        }
        return result;
    }

    // ------------------------------------------------------------------
    //  三重判定
    // ------------------------------------------------------------------

    private record LibrarySignals(
            String fabricVersion,
            String quiltVersion,
            String forgeVersion,
            String neoForgeVersion,
            String liteLoaderVersion,
            String optiFineVersion,
            String legacyFabricVersion,
            String cleanroomVersion,
            boolean fabric,
            boolean quilt,
            boolean forge,
            boolean neoForge,
            boolean liteLoader,
            boolean optifine,
            boolean legacyFabric,
            boolean cleanroom,
            boolean morrow) {
    }

    private static final LibrarySignals NONE = new LibrarySignals(
            "", "", "", "", "", "", "", "",
            false, false, false, false, false, false, false, false, false);

    private static LibrarySignals librarySignals(List<VersionManifestLocator.ChainEntry> entries) {
        String fabric = "";
        String quilt = "";
        String forge = "";
        String neoForge = "";
        String liteLoader = "";
        String optiFine = "";
        String legacyFabric = "";
        String cleanroom = "";
        boolean hasFabric = false;
        boolean hasQuilt = false;
        boolean hasForge = false;
        boolean hasNeoForge = false;
        boolean hasLiteLoader = false;
        boolean hasOptifine = false;
        boolean hasLegacyFabric = false;
        boolean hasCleanroom = false;
        boolean hasMorrow = false;

        for (VersionManifestLocator.ChainEntry entry : entries) {
            for (String coordinate : entry.summary().libraries()) {
                String[] parts = coordinate.split(":");
                if (parts.length < 2) {
                    continue;
                }
                String group = parts[0].toLowerCase(Locale.ROOT);
                String artifact = parts[1].toLowerCase(Locale.ROOT);
                String version = parts.length > 2 ? parts[2].trim() : "";
                if (group.equals("net.fabricmc") && artifact.equals("fabric-loader")) {
                    hasFabric = true;
                    fabric = firstNonBlank(fabric, version);
                } else if (group.equals("org.quiltmc") && artifact.equals("quilt-loader")) {
                    hasQuilt = true;
                    quilt = firstNonBlank(quilt, version);
                } else if (group.equals("net.minecraftforge") && artifact.equals("forge")) {
                    hasForge = true;
                    forge = firstNonBlank(forge, version);
                } else if (group.equals("net.neoforged")
                        && (artifact.equals("neoforge") || artifact.equals("forge"))) {
                    // NeoForge 1.20.1 时代发布在 net.neoforged:forge 下（1.20.2+ 才叫 neoforge）。
                    hasNeoForge = true;
                    neoForge = firstNonBlank(neoForge, version);
                } else if (group.equals("com.mumfrey") && artifact.equals("liteloader")) {
                    hasLiteLoader = true;
                    liteLoader = firstNonBlank(liteLoader, version);
                } else if (group.equals("optifine") || artifact.equals("optifine")
                        || artifact.startsWith("optifine")) {
                    hasOptifine = true;
                    optiFine = firstNonBlank(optiFine, version);
                } else if (group.equals("net.legacyfabric")) {
                    hasLegacyFabric = true;
                    legacyFabric = firstNonBlank(legacyFabric, version);
                } else if (group.startsWith("com.cleanroommc")) {
                    hasCleanroom = true;
                    cleanroom = firstNonBlank(cleanroom, version);
                } else if (group.contains("morrow") || artifact.contains("morrow")) {
                    hasMorrow = true;
                }
            }
        }
        return new LibrarySignals(fabric, quilt, forge, neoForge, liteLoader, optiFine,
                legacyFabric, cleanroom, hasFabric, hasQuilt, hasForge, hasNeoForge,
                hasLiteLoader, hasOptifine, hasLegacyFabric, hasCleanroom, hasMorrow);
    }

    /**
     * 选择加载器。优先级（从可靠到兜底）：
     * libraries → 版本 ID → mainClass → patches。
     */
    private record LoaderChoice(LoaderKind loader, String version, String evidence) {
    }

    private static final LoaderChoice UNKNOWN = new LoaderChoice(
            LoaderKind.LOADER_KIND_VANILLA, "", "");

    private static LoaderChoice chooseLoader(LibrarySignals libs, IdSignal id,
                                             String mainClass, String patchSignal) {
        // 1) libraries：最可靠
        if (libs.cleanroom()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_CLEANROOM, libs.cleanroomVersion(),
                    "libraries=com.cleanroommc");
        }
        if (libs.fabric() && (libs.forge() || libs.neoForge())) {
            // Forbric 的语义就是「同一个实例里同时承载 Fabric 与 Forge/NeoForge」。
            return new LoaderChoice(LoaderKind.LOADER_KIND_FORBRIC, "", "libraries=fabric+forge");
        }
        if (libs.morrow()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_MORROW, "", "libraries=morrow");
        }
        if (libs.neoForge()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_NEOFORGE, libs.neoForgeVersion(),
                    "libraries=net.neoforged");
        }
        if (libs.forge()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_FORGE, libs.forgeVersion(),
                    "libraries=net.minecraftforge:forge");
        }
        if (libs.quilt()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_QUILT, libs.quiltVersion(),
                    "libraries=quilt-loader");
        }
        if (libs.fabric()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_FABRIC, libs.fabricVersion(),
                    "libraries=fabric-loader");
        }
        if (libs.legacyFabric()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_LEGACY_FABRIC, libs.legacyFabricVersion(),
                    "libraries=net.legacyfabric");
        }
        if (libs.liteLoader()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_LITELOADER, libs.liteLoaderVersion(),
                    "libraries=com.mumfrey:liteloader");
        }
        // 2) 版本 ID（安装器/玩家命名）
        if (id.loader() != null) {
            // ID 只能给出「哪个加载器」，版本号仍以库坐标为准（ID 里的可能是任意后缀）。
            if (id.loader() == LoaderKind.LOADER_KIND_OPTIFINE && libs.optifine()) {
                return new LoaderChoice(LoaderKind.LOADER_KIND_OPTIFINE, libs.optiFineVersion(),
                        "id+libraries=optifine");
            }
            return new LoaderChoice(id.loader(), id.loaderVersion(), "id=" + id.evidence());
        }
        // 3) mainClass（KnotClient / LiteLoaderTweaker 等独有主类）
        String lowerMain = mainClass.toLowerCase(Locale.ROOT);
        if (lowerMain.contains("quiltmc")) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_QUILT, "", "mainClass=" + mainClass);
        }
        if (lowerMain.contains("fabricmc") || lowerMain.contains("fabric.loader")
                || lowerMain.contains("fabric-loader")) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_FABRIC, "", "mainClass=" + mainClass);
        }
        if (lowerMain.contains("liteloader")) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_LITELOADER, "", "mainClass=" + mainClass);
        }
        if (lowerMain.contains("cleanroom")) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_CLEANROOM, "", "mainClass=" + mainClass);
        }
        if (lowerMain.contains("morrow")) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_MORROW, "", "mainClass=" + mainClass);
        }
        // 4) 清单 patches（HMCL 兼容格式把加载器登记成 patch 组件）
        if (!patchSignal.isEmpty()) {
            LoaderKind kind = switch (patchSignal) {
                case "neoforge" -> LoaderKind.LOADER_KIND_NEOFORGE;
                case "forge" -> LoaderKind.LOADER_KIND_FORGE;
                case "quilt" -> LoaderKind.LOADER_KIND_QUILT;
                case "fabric" -> LoaderKind.LOADER_KIND_FABRIC;
                case "legacyfabric" -> LoaderKind.LOADER_KIND_LEGACY_FABRIC;
                case "liteloader" -> LoaderKind.LOADER_KIND_LITELOADER;
                case "cleanroom" -> LoaderKind.LOADER_KIND_CLEANROOM;
                case "forbric" -> LoaderKind.LOADER_KIND_FORBRIC;
                case "morrow" -> LoaderKind.LOADER_KIND_MORROW;
                default -> LoaderKind.LOADER_KIND_VANILLA;
            };
            if (kind != LoaderKind.LOADER_KIND_VANILLA) {
                return new LoaderChoice(kind, "", "patches=" + patchSignal);
            }
        }
        // 5) 只有 OptiFine：把它当加载器（原版 + OptiFine 的独立安装就是这样）
        if (libs.optifine()) {
            return new LoaderChoice(LoaderKind.LOADER_KIND_OPTIFINE, libs.optiFineVersion(),
                    "libraries=optifine");
        }
        return UNKNOWN;
    }

    private static String firstMainClass(List<VersionManifestLocator.ChainEntry> entries) {
        for (VersionManifestLocator.ChainEntry entry : entries) {
            if (!entry.summary().mainClass().isEmpty()) {
                return entry.summary().mainClass();
            }
        }
        return "";
    }

    /** patches 里命中的加载器关键字（按可靠性排序）；空 = 没有。 */
    private static String patchSignal(List<VersionManifestLocator.ChainEntry> entries) {
        boolean fabric = false;
        boolean quilt = false;
        boolean forge = false;
        boolean neoForge = false;
        boolean legacyFabric = false;
        boolean liteLoader = false;
        boolean cleanroom = false;
        boolean forbric = false;
        boolean morrow = false;
        for (VersionManifestLocator.ChainEntry entry : entries) {
            for (String id : entry.summary().patchIds()) {
                String lower = id.toLowerCase(Locale.ROOT);
                if (lower.contains("forbric")) {
                    forbric = true;
                } else if (lower.contains("morrow")) {
                    morrow = true;
                } else if (lower.contains("cleanroom")) {
                    cleanroom = true;
                } else if (lower.contains("neoforge")) {
                    neoForge = true;
                } else if (lower.contains("legacyfabric") || lower.contains("legacy-fabric")) {
                    legacyFabric = true;
                } else if (lower.contains("quilt")) {
                    quilt = true;
                } else if (lower.contains("fabric")) {
                    fabric = true;
                } else if (lower.contains("liteloader")) {
                    liteLoader = true;
                } else if (lower.contains("forge")) {
                    forge = true;
                }
            }
        }
        if (forbric) {
            return "forbric";
        }
        if (morrow) {
            return "morrow";
        }
        if (cleanroom) {
            return "cleanroom";
        }
        if (neoForge) {
            return "neoforge";
        }
        if (forge) {
            return "forge";
        }
        if (quilt) {
            return "quilt";
        }
        if (fabric) {
            return "fabric";
        }
        if (legacyFabric) {
            return "legacyfabric";
        }
        if (liteLoader) {
            return "liteloader";
        }
        return "";
    }

    // ------------------------------------------------------------------
    //  版本 ID 解析（安装器命名约定）
    // ------------------------------------------------------------------

    private record IdSignal(LoaderKind loader, String loaderVersion, String gameVersionHint,
                            boolean optifine, String evidence) {
    }

    private static final IdSignal NO_ID_SIGNAL = new IdSignal(null, "", "", false, "");

    private static IdSignal idSignal(String versionId) {
        if (versionId == null || versionId.isBlank()) {
            return NO_ID_SIGNAL;
        }
        String lower = versionId.toLowerCase(Locale.ROOT);

        if (lower.contains("forbric")) {
            return signal(versionId, LoaderKind.LOADER_KIND_FORBRIC, "", "");
        }
        if (lower.contains("morrow")) {
            return signal(versionId, LoaderKind.LOADER_KIND_MORROW, "", "");
        }
        if (lower.contains("cleanroom")) {
            return signal(versionId, LoaderKind.LOADER_KIND_CLEANROOM,
                    tailAfter(versionId, "cleanroom"), "");
        }
        if (lower.contains("neoforge")) {
            String rest = tailAfter(versionId, "neoforge");
            return signal(versionId, LoaderKind.LOADER_KIND_NEOFORGE, rest, neoForgeGameHint(rest));
        }
        if (lower.contains("legacyfabric") || lower.contains("legacy-fabric")) {
            String rest = lower.contains("legacyfabric")
                    ? tailAfter(versionId, "legacyfabric") : tailAfter(versionId, "legacy-fabric");
            return signal(versionId, LoaderKind.LOADER_KIND_LEGACY_FABRIC, rest, "");
        }
        if (lower.contains("quilt")) {
            return fabricFamilySignal(versionId, "quilt", "quilt-loader", LoaderKind.LOADER_KIND_QUILT);
        }
        if (lower.contains("fabric")) {
            return fabricFamilySignal(versionId, "fabric", "fabric-loader", LoaderKind.LOADER_KIND_FABRIC);
        }
        if (lower.contains("liteloader")) {
            String rest = tailAfter(versionId, "liteloader");
            return signal(versionId, LoaderKind.LOADER_KIND_LITELOADER, rest, extractGameVersion(versionId));
        }
        if (lower.contains("forge")) {
            // 注意：neoforge 已在上面处理，这里只剩 Forge 本身。
            String rest = lower.contains("-forge-") ? tailAfter(versionId, "forge")
                    : tailAfter(versionId, "forge");
            return signal(versionId, LoaderKind.LOADER_KIND_FORGE, rest, extractGameVersion(versionId));
        }
        if (lower.contains("optifine")) {
            String rest = tailAfter(versionId, "optifine");
            return new IdSignal(LoaderKind.LOADER_KIND_OPTIFINE, stripLeadingPunctuation(rest),
                    extractGameVersion(versionId), true, versionId);
        }
        return NO_ID_SIGNAL;
    }

    private static IdSignal signal(String versionId, LoaderKind loader, String loaderVersion,
                                   String gameVersionHint) {
        return new IdSignal(loader, stripLeadingPunctuation(loaderVersion),
                stripLeadingPunctuation(gameVersionHint), false, versionId);
    }

    /**
     * Fabric/Quilt 的 ID 约定：{@code fabric-loader-<loaderVer>-<gameVer>}；
     * 也兼容 {@code fabric-<gameVer>} 这类简写（此时只有 gameVersion 提示）。
     */
    private static IdSignal fabricFamilySignal(String versionId, String token, String fullToken,
                                               LoaderKind loader) {
        String lower = versionId.toLowerCase(Locale.ROOT);
        int fullIndex = lower.indexOf(fullToken + "-");
        if (fullIndex >= 0) {
            String rest = versionId.substring(fullIndex + fullToken.length() + 1);
            int dash = rest.indexOf('-');
            if (dash > 0) {
                String loaderVersion = rest.substring(0, dash);
                String gameVersion = rest.substring(dash + 1);
                return new IdSignal(loader, loaderVersion, gameVersion, false, versionId);
            }
            return new IdSignal(loader, rest, extractGameVersion(versionId), false, versionId);
        }
        int tokenIndex = lower.indexOf(token);
        if (tokenIndex >= 0) {
            return new IdSignal(loader, "", extractGameVersion(versionId), false, versionId);
        }
        return NO_ID_SIGNAL;
    }

    /** {@code neoforge-21.1.216} → MC 1.21.1 的约定映射（NeoForge 版本号前两段 = MC 版本）。 */
    static String neoForgeGameHint(String neoforgeVersion) {
        String[] parts = stripLeadingPunctuation(neoforgeVersion).split("\\.");
        if (parts.length < 2) {
            return "";
        }
        try {
            int major = Integer.parseInt(parts[0]);
            int minor = Integer.parseInt(parts[1].replaceAll("[^0-9].*$", ""));
            String mc = "1." + major + (minor > 0 ? "." + minor : "");
            // 只有像 20.x / 21.x 这种「MC 版本两位」的才可信；其它形态（如旧版 47.x）不猜。
            return major >= 19 ? mc : "";
        } catch (NumberFormatException e) {
            return "";
        }
    }

    /** 取 token 之后的部分（token 之后立即是 '-' / '_' / 空格时跳过分隔符）。 */
    private static String tailAfter(String text, String token) {
        int index = text.toLowerCase(Locale.ROOT).indexOf(token.toLowerCase(Locale.ROOT));
        if (index < 0) {
            return "";
        }
        String rest = text.substring(index + token.length());
        int start = 0;
        while (start < rest.length()
                && (rest.charAt(start) == '-' || rest.charAt(start) == '_'
                || rest.charAt(start) == ' ' || rest.charAt(start) == '.')) {
            start++;
        }
        return rest.substring(start);
    }

    private static String stripLeadingPunctuation(String text) {
        String result = text == null ? "" : text.trim();
        int start = 0;
        while (start < result.length()
                && (result.charAt(start) == '-' || result.charAt(start) == '_'
                || result.charAt(start) == ' ')) {
            start++;
        }
        return result.substring(start).trim();
    }

    static String extractGameVersion(String text) {
        if (text == null) {
            return "";
        }
        Matcher matcher = GAME_VERSION_PATTERN.matcher(text);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String gameVersion(VersionManifestLocator.Chain chain,
                                      IdSignal id, String dirId) {
        if (chain.complete()) {
            VersionManifestLocator.ChainEntry root = chain.root();
            if (!root.summary().id().isEmpty()) {
                return root.summary().id();
            }
            String fromId = extractGameVersion(root.versionId());
            return fromId.isEmpty() ? root.versionId() : fromId;
        }
        // 链断了（父版本缺失）：先看叶子清单声明的 inheritsFrom，它就是游戏版本。
        String inherits = chain.leaf().summary().inheritsFrom();
        if (!inherits.isEmpty()) {
            return inherits;
        }
        if (!id.gameVersionHint().isEmpty()) {
            return id.gameVersionHint();
        }
        String fromId = extractGameVersion(dirId);
        return fromId.isEmpty() ? dirId : fromId;
    }

    private static String firstNonBlank(String first, String second) {
        return first != null && !first.isEmpty() ? first : second;
    }
}
