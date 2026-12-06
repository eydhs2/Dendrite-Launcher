package org.dendrite.core.launch;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.install.MavenCoords;
import org.dendrite.core.install.MetaLoaderInstaller;
import org.dendrite.core.instance.VersionManifestLocator;
import org.dendrite.core.java.JavaSuitability;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 启动命令构造器。
 *
 * <p>把版本 JSON（含 {@code inheritsFrom} 继承链，例如 Fabric → 原版）解析成一条完整的
 * JVM 命令行。这是启动器最容易出错、也最需要精确的地方：
 * <ul>
 *   <li>库要按 {@code rules} 过滤，且子版本库优先于父版本；</li>
 *   <li>JVM 参数既可能来自 {@code arguments.jvm}（现代），也可能是隐含默认（旧版）；</li>
 *   <li>所有 {@code ${...}} 占位符必须全部替换，漏一个游戏就起不来。</li>
 * </ul>
 */
public final class LaunchCommandBuilder {

    private static final Logger LOG = LoggerFactory.getLogger(LaunchCommandBuilder.class);

    private LaunchCommandBuilder() {
    }

    /** 启动所需的账号与网络上下文。 */
    public record LaunchSpec(
            String versionId,
            GameDirectory.Isolation isolation,
            String javaPath,
            int maxMemoryMb,
            int minMemoryMb,
            List<String> extraJvmArgs,
            List<String> extraGameArgs,
            String username,
            String uuid,
            String accessToken,
            String userType,
            int width,
            int height,
            String serverAddress,
            /** 本次启动的署名与标记（品牌参数 + 唯一 sessionId）。 */
            LaunchMark mark) {

        /** 换一个启动标记（测试与重试场景用）。 */
        public LaunchSpec withMark(LaunchMark newMark) {
            return new LaunchSpec(versionId, isolation, javaPath, maxMemoryMb, minMemoryMb,
                    extraJvmArgs, extraGameArgs, username, uuid, accessToken, userType,
                    width, height, serverAddress, newMark);
        }
    }

    /** 构造结果。 */
    public record Built(
            List<String> command,
            String mainClass,
            List<Path> classpath,
            Path nativesDirectory,
            String assetsIndexName,
            String rootVersionId) {
    }

    /**
     * 构造命令行。
     *
     * @param game 游戏目录（{@code .minecraft}），提供 versions/libraries/assets
     * @param spec 启动规格
     */
    public static Built build(GameDirectory game, LaunchSpec spec) throws IOException {
        Path versionsDir = game.versionsDir();
        JsonObject merged = loadMergedVersion(versionsDir, spec.versionId());

        String rootVersionId = merged.has("inheritsFrom")
                ? merged.get("inheritsFrom").getAsString() : spec.versionId();

        String mainClass = merged.has("mainClass") ? merged.get("mainClass").getAsString() : null;
        if (mainClass == null) {
            throw new IOException("版本 " + spec.versionId() + " 缺少 mainClass，无法启动");
        }

        // ---- 类路径 ----
        List<Path> classpath = collectClasspath(merged, game.librariesDir(), versionsDir,
                rootVersionId);
        if (classpath.isEmpty()) {
            throw new IOException("版本 " + spec.versionId() + " 没有可用的库文件，请先安装");
        }

        Path nativesDir = game.nativesDir(rootVersionId);
        // ${game_directory} 在隔离模式下指向 versions/<id>，与 HMCL 的行为一致
        Path workDir = game.instanceDataDir(spec.versionId(), spec.isolation());
        String assetsIndex = merged.has("assetIndex")
                ? merged.getAsJsonObject("assetIndex").get("id").getAsString()
                : merged.has("assets") ? merged.get("assets").getAsString() : "legacy";

        // ---- 考古（1.6 之前）资源布局 ----
        // 旧索引要求把对象按原始文件名铺进 assets/virtual/<indexId>（部分构建还要
        // <gameDir>/resources），启动时把该目录当作 --assetsDir。安装阶段已经铺过一次，
        // 这里再查一次是**启动期安全网**：手工拷贝游戏目录、或安装中断后重试时也能自愈。
        Path launchAssetsDir = game.assetsDir();
        if (org.dendrite.core.legacy.LegacyCatalog.isLegacy(spec.versionId())) {
            Path indexFile = game.assetIndexesDir().resolve(assetsIndex + ".json");
            var indexJson = org.dendrite.core.legacy.LegacyAssets.readIndex(indexFile);
            if (indexJson.isPresent()) {
                var index = indexJson.get();
                if (org.dendrite.core.legacy.LegacyAssets.isLegacyIndex(index)) {
                    Path virtualRoot = org.dendrite.core.legacy.LegacyAssets.virtualRoot(
                            game.assetsDir(), assetsIndex);
                    org.dendrite.core.legacy.LegacyAssets.materialize(index,
                            game.assetObjectsDir(), virtualRoot,
                            game.root().resolve("resources"));
                    launchAssetsDir = org.dendrite.core.legacy.LegacyAssets.resolveLaunchAssetsDir(
                            index, assetsIndex, game.assetsDir());
                }
            }
        }
        final Path assetsDirForLaunch = launchAssetsDir;

        // ---- 占位符替换表 ----
        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("auth_player_name", spec.username());
        placeholders.put("version_name", spec.versionId());
        placeholders.put("game_directory", workDir.toString());
        placeholders.put("assets_root", assetsDirForLaunch.toString());
        placeholders.put("game_assets", assetsDirForLaunch.toString());
        placeholders.put("assets_index_name", assetsIndex);
        placeholders.put("auth_uuid", spec.uuid());
        placeholders.put("auth_access_token", spec.accessToken());
        placeholders.put("auth_session", spec.accessToken());
        placeholders.put("user_type", spec.userType() == null ? "msa" : spec.userType());
        placeholders.put("version_type", merged.has("type") ? merged.get("type").getAsString() : "release");
        placeholders.put("classpath", String.join(java.io.File.pathSeparator,
                classpath.stream().map(Path::toString).toList()));
        placeholders.put("natives_directory", nativesDir.toString());
        placeholders.put("library_directory", game.librariesDir().toString());
        placeholders.put("libraries_directory", game.librariesDir().toString());
        Path primaryJar = resolvePrimaryJar(versionsDir, rootVersionId);
        placeholders.put("primary_jar", primaryJar.toString());
        placeholders.put("primary_jar_name", primaryJar.getFileName().toString());
        placeholders.put("file_separator", java.io.File.separator);
        placeholders.put("classpath_separator", java.io.File.pathSeparator);
        placeholders.put("launcher_name", LauncherBrand.NAME);
        placeholders.put("launcher_version", LauncherBrand.VERSION);
        placeholders.put("resolution_width", String.valueOf(spec.width()));
        placeholders.put("resolution_height", String.valueOf(spec.height()));
        placeholders.put("clientid", "");
        placeholders.put("auth_xuid", "");

        // ---- JVM 参数 ----
        List<String> jvmArgs = new ArrayList<>();
        jvmArgs.add(preferWindowlessJava(spec.javaPath()));
        jvmArgs.add("-Xmx" + Math.max(512, spec.maxMemoryMb()) + "M");
        if (spec.minMemoryMb() > 0) {
            jvmArgs.add("-Xms" + spec.minMemoryMb() + "M");
        }
        jvmArgs.add("-Dfile.encoding=UTF-8");
        jvmArgs.add("-Djava.library.path=" + nativesDir);

        // ---- 署名（谁启动的）----
        // Minecraft 官方约定的品牌参数，游戏会把它写进日志与崩溃报告；
        // 没有这几个参数时，崩溃日志无法区分是哪个启动器拉起的。
        jvmArgs.add("-Dminecraft.launcher.brand=" + LauncherBrand.NAME);
        jvmArgs.add("-Dminecraft.launcher.version=" + LauncherBrand.VERSION);
        jvmArgs.add("-Dminecraft.launcher.brand.url=" + LauncherBrand.URL);

        // ---- 标记（是哪一次启动）----
        // 含每次启动唯一的 sessionId，用于进程反查、已运行检测与孤儿清理。
        jvmArgs.addAll(spec.mark().jvmProperties());
        spec.mark().log();

        List<String> declaredJvm = repairBootstrapIgnoreList(merged,
                readArgumentArray(merged, "jvm", placeholders), classpath, primaryJar);
        if (declaredJvm.isEmpty()) {
            // 旧版本没有 arguments.jvm，使用官方默认
            jvmArgs.add("-cp");
            jvmArgs.add(placeholders.get("classpath"));
        } else {
            jvmArgs.addAll(declaredJvm);
        }
        if (spec.extraJvmArgs() != null) {
            jvmArgs.addAll(spec.extraJvmArgs());
        }

        jvmArgs.add(mainClass);

        // ---- 游戏参数 ----
        List<String> gameArgs = new ArrayList<>(readArgumentArray(merged, "game", placeholders));
        if (gameArgs.isEmpty() && merged.has("minecraftArguments")) {
            // 1.12 及更早
            for (String part : merged.get("minecraftArguments").getAsString().split(" +")) {
                if (!part.isBlank()) {
                    gameArgs.add(substitute(part, placeholders));
                }
            }
        }
        if (spec.extraGameArgs() != null) {
            gameArgs.addAll(spec.extraGameArgs());
        }
        if (spec.serverAddress() != null && !spec.serverAddress().isBlank()) {
            String address = spec.serverAddress();
            int colon = address.lastIndexOf(':');
            if (colon > 0) {
                gameArgs.add("--server");
                gameArgs.add(address.substring(0, colon));
                gameArgs.add("--port");
                gameArgs.add(address.substring(colon + 1));
            } else {
                gameArgs.add("--server");
                gameArgs.add(address);
            }
        }

        jvmArgs.addAll(gameArgs);

        Built built = new Built(jvmArgs, mainClass, classpath, nativesDir, assetsIndex, rootVersionId);
        LOG.info("启动命令已构造：version={} mainClass={} classpath={} 项 参数总长={}",
                spec.versionId(), mainClass, classpath.size(), built.command().size());
        return built;
    }

    // ------------------------------------------------------------------

    /**
     * 修复 Forge / NeoForge 的 BootstrapLauncher 排除列表，不改变其它 JVM 参数的顺序。
     *
     * <p>官方 profile 中的 {@code ${version_name}.jar} 是子版本名，但继承启动实际使用原版
     * jar。不排除它会让原版自动模块与 Forge 的补丁模块重复导出包（真实异常：
     * {@code ResolutionException: Modules minecraft and _1._20._1 export package ...}）。
     * 0.1.17 起匹配文件名；更老版本匹配整个路径，需按文件名筛库再生成具体路径，
     * 避免父目录恰好含有 asm / forge- / client-extra 时误排所有库。
     * 行为对照 HMCL DefaultLauncher 与 LaunchManifestNormalizer，独立实现。
     */
    private static List<String> repairBootstrapIgnoreList(JsonObject version, List<String> arguments,
                                                          List<Path> classpath, Path primaryJar) {
        if (!"cpw.mods.bootstraplauncher.BootstrapLauncher".equals(
                version.get("mainClass").getAsString()) || !version.has("libraries")) {
            return arguments;
        }
        String bootstrapVersion = null;
        boolean forge = false;
        for (JsonElement entry : version.getAsJsonArray("libraries")) {
            JsonObject library = entry.getAsJsonObject();
            if (!library.has("name") || !OsRules.isAllowed(library)) {
                continue;
            }
            MavenCoords coords = MavenCoords.parse(library.get("name").getAsString());
            if ("cpw.mods".equals(coords.group()) && "bootstraplauncher".equals(coords.artifact())) {
                bootstrapVersion = coords.version();
            }
            forge |= coords.group().equals("net.minecraftforge") || coords.group().equals("net.neoforged");
        }
        if (!forge || bootstrapVersion == null) {
            return arguments;
        }
        boolean fileNamesOnly = MetaLoaderInstaller.compareVersions(bootstrapVersion, "0.1.17") >= 0;
        List<String> repaired = new ArrayList<>(arguments.size());
        for (String argument : arguments) {
            if (!argument.startsWith("-DignoreList=")) {
                repaired.add(argument);
                continue;
            }
            LinkedHashSet<String> ignored = new LinkedHashSet<>();
            String[] original = argument.substring("-DignoreList=".length()).split(",");
            if (fileNamesOnly) {
                for (String name : original) {
                    if (!name.isBlank()) {
                        ignored.add(name);
                    }
                }
                ignored.add(primaryJar.getFileName().toString());
            } else {
                ignored.add(primaryJar.toAbsolutePath().normalize().toString());
                for (Path jar : classpath) {
                    String fileName = jar.getFileName().toString();
                    for (String token : original) {
                        if (!token.isBlank() && fileName.contains(token)) {
                            ignored.add(jar.toAbsolutePath().normalize().toString());
                            break;
                        }
                    }
                }
            }
            repaired.add("-DignoreList=" + String.join(",", ignored));
        }
        return repaired;
    }

    /** 从实际版本元数据读取 Java 要求，不把 Forge/Fabric 子版本目录名当成 MC 版本号。 */
    public static int requiredJavaMajor(Path versionsDir, String versionId) throws IOException {
        JsonObject version = loadMergedVersion(versionsDir, versionId);
        if (version.has("javaVersion") && version.getAsJsonObject("javaVersion").has("majorVersion")) {
            return version.getAsJsonObject("javaVersion").get("majorVersion").getAsInt();
        }
        String minecraftVersion = version.has("inheritsFrom")
                ? version.get("inheritsFrom").getAsString() : versionId;
        return JavaSuitability.requiredMajor(minecraftVersion);
    }

    /** 读取 {@code arguments.<key>}，处理 {@code rules} 与变量替换。 */
    private static List<String> readArgumentArray(JsonObject version, String key,
                                                  Map<String, String> placeholders) {
        List<String> result = new ArrayList<>();
        if (!version.has("arguments") || !version.getAsJsonObject("arguments").has(key)) {
            return result;
        }
        JsonArray array = version.getAsJsonObject("arguments").getAsJsonArray(key);
        for (JsonElement element : array) {
            if (element.isJsonPrimitive()) {
                result.add(substitute(element.getAsString(), placeholders));
                continue;
            }
            JsonObject conditional = element.getAsJsonObject();
            if (!OsRules.isAllowed(conditional)) {
                continue;
            }
            if (conditional.has("value")) {
                JsonElement value = conditional.get("value");
                if (value.isJsonArray()) {
                    for (JsonElement item : value.getAsJsonArray()) {
                        result.add(substitute(item.getAsString(), placeholders));
                    }
                } else {
                    result.add(substitute(value.getAsString(), placeholders));
                }
            } else if (conditional.has("values")) {
                for (JsonElement item : conditional.getAsJsonArray("values")) {
                    result.add(substitute(item.getAsString(), placeholders));
                }
            }
        }
        return result;
    }

    /** 把 {@code ${key}} 替换成实际值；未知占位符保留原样并记日志，便于排查。 */
    static String substitute(String value, Map<String, String> placeholders) {
        String result = value;
        for (Map.Entry<String, String> entry : placeholders.entrySet()) {
            String token = "${" + entry.getKey() + "}";
            if (result.contains(token)) {
                result = result.replace(token, entry.getValue() == null ? "" : entry.getValue());
            }
        }
        if (result.contains("${")) {
            LOG.warn("存在未替换的启动参数占位符：{}", result);
        }
        return result;
    }

    /** 加载版本 JSON 并沿 {@code inheritsFrom} 合并。 */
    public static JsonObject loadMergedVersion(Path versionsDir, String versionId) throws IOException {
        JsonObject child = readVersionJson(versionsDir, versionId);
        String parentId = child.has("inheritsFrom") ? child.get("inheritsFrom").getAsString() : null;
        if (parentId == null) {
            return child;
        }
        JsonObject parent = readVersionJson(versionsDir, parentId);

        JsonObject merged = child.deepCopy();
        // 父版本补全子版本缺失的标量字段
        for (String field : new String[]{"mainClass", "assets", "assetIndex", "downloads",
                "type", "logging", "javaVersion", "releaseTime", "time"}) {
            if (!merged.has(field) && parent.has(field)) {
                merged.add(field, parent.get(field));
            }
        }
        // 库仍是子在前；参数按父 → 子合并，保持 profile 内顺序且让子参数最后覆盖。
        merged.add("libraries", concatArrays(child, parent, "libraries"));
        JsonObject mergedArgs = new JsonObject();
        for (String key : new String[]{"jvm", "game"}) {
            JsonObject childArgs = child.has("arguments") ? child.getAsJsonObject("arguments") : null;
            JsonObject parentArgs = parent.has("arguments") ? parent.getAsJsonObject("arguments") : null;
            JsonArray combined = new JsonArray();
            appendArray(combined, parentArgs, key);
            appendArray(combined, childArgs, key);
            if (!combined.isEmpty()) {
                mergedArgs.add(key, combined);
            }
        }
        if (!mergedArgs.isEmpty()) {
            merged.add("arguments", mergedArgs);
        }
        return merged;
    }

    /**
     * 读取版本清单：走 {@link VersionManifestLocator} 的回退规则。
     *
     * <p>为什么启动也要走回退：扫描优先后，列表里可能出现「清单名不是 &lt;id&gt;.json」
     * 的版本（HMCL/PCL/手动拷贝留下的）。如果启动器还只认约定名，就会出现
     * 「列表能看到、点启动说找不到版本配置」的自相矛盾。
     */
    private static JsonObject readVersionJson(Path versionsDir, String versionId) throws IOException {
        try {
            VersionManifestLocator.Found found = VersionManifestLocator.find(versionsDir, versionId);
            return VersionManifestLocator.read(found.manifestPath());
        } catch (VersionManifestLocator.LocateException
                 | VersionManifestLocator.ManifestException e) {
            throw new IOException("找不到可用的版本配置：" + versionsDir.resolve(versionId)
                    + "（" + e.getMessage() + "）", e);
        }
    }

    /**
     * 根版本的主 jar：清单 {@code jar} 字段优先，否则 manifest 同名 sibling。
     * 路径**不保证存在**（调用方自己判断并降级为警告）。
     */
    private static Path resolvePrimaryJar(Path versionsDir, String versionId) {
        try {
            VersionManifestLocator.Found found = VersionManifestLocator.find(versionsDir, versionId);
            JsonObject manifest = VersionManifestLocator.read(found.manifestPath());
            return VersionManifestLocator.primaryJar(versionsDir, found.manifestPath(),
                    VersionManifestLocator.summarize(manifest)).path();
        } catch (VersionManifestLocator.LocateException
                 | VersionManifestLocator.ManifestException e) {
            return versionsDir.resolve(versionId).resolve(versionId + ".jar");
        }
    }

    private static JsonArray concatArrays(JsonObject child, JsonObject parent, String field) {
        JsonArray array = new JsonArray();
        if (child.has(field)) {
            for (JsonElement element : child.getAsJsonArray(field)) {
                array.add(element);
            }
        }
        if (parent.has(field)) {
            for (JsonElement element : parent.getAsJsonArray(field)) {
                array.add(element);
            }
        }
        return array;
    }

    private static void appendArray(JsonArray target, JsonObject source, String key) {
        if (source == null || !source.has(key)) {
            return;
        }
        for (JsonElement element : source.getAsJsonArray(key)) {
            target.add(element);
        }
    }

    /**
     * 汇总类路径。
     *
     * <p><b>顺序很重要</b>：版本自身的 client jar（{@code versions/<id>/<id>.jar}）必须排在
     * 第一位，否则 {@code net.minecraft.client.main.Main} 之类的主类根本找不到——
     * 这是实测踩到的坑（曾报 {@code ClassNotFoundException}）。
     * 之后才是按 {@code rules} 过滤后的库，且子版本库优先于父版本。
     */
    private static List<Path> collectClasspath(JsonObject version, Path librariesDir,
                                               Path versionsDir, String rootVersionId) {
        LinkedHashSet<Path> classpath = new LinkedHashSet<>();

        // 1) 版本自身的 jar（根版本的 jar 才是含游戏本体的那个）
        //    扫描优先后 jar 名不一定等于版本目录名：清单 jar 字段 / manifest 同名 sibling 优先。
        Path clientJar = resolvePrimaryJar(versionsDir, rootVersionId);
        if (Files.isRegularFile(clientJar)) {
            classpath.add(clientJar);
        } else {
            LOG.warn("缺少版本本体 jar（游戏很可能无法启动）：{}", clientJar);
        }

        // 2) 库
        if (!version.has("libraries")) {
            return new ArrayList<>(classpath);
        }
        for (JsonElement element : version.getAsJsonArray("libraries")) {
            JsonObject library = element.getAsJsonObject();
            if (!OsRules.isAllowed(library)) {
                continue;
            }
            JsonObject downloads = library.has("downloads")
                    ? library.getAsJsonObject("downloads") : null;
            JsonObject artifact = downloads != null && downloads.has("artifact")
                    ? downloads.getAsJsonObject("artifact") : null;
            String relativePath;
            if (artifact != null && artifact.has("path")) {
                relativePath = artifact.get("path").getAsString();
            } else if (library.has("name") && !library.has("natives")) {
                // installer 生成的 client-extra 等库可能只有 Maven 坐标，没有下载元数据。
                relativePath = MavenCoords.parse(library.get("name").getAsString()).relativePath();
            } else {
                continue;
            }
            Path jar = librariesDir.resolve(relativePath.replace('/', java.io.File.separatorChar));
            if (Files.isRegularFile(jar)) {
                classpath.add(jar);
            } else {
                LOG.warn("类路径缺失库文件（安装可能不完整）：{}", jar);
            }
        }
        return new ArrayList<>(classpath);
    }

    /**
     * 把 {@code java.exe} 换成同级目录下的 {@code javaw.exe}。
     *
     * <p>为什么需要这一步：{@code java.exe} 是**控制台子系统**程序，
     * 被一个没有控制台的进程（Core）拉起时，Windows 会给它分配一个新的控制台窗口，
     * 用户看到的就是「启动游戏时弹出一个黑色 JAVA 窗口」。
     * {@code javaw.exe} 是同一份运行时的 GUI 子系统入口，不创建控制台，
     * 而 stdout/stderr 依然可以重定向 —— 日志读取完全不受影响。
     *
     * <p>非 Windows、找不到 javaw、或路径本来就不是 java.exe 时，原样返回。
     */
    public static String preferWindowlessJava(String javaPath) {
        if (javaPath == null || javaPath.isBlank()) {
            return javaPath;
        }
        String lower = javaPath.toLowerCase(java.util.Locale.ROOT);
        if (!lower.endsWith("java.exe") || lower.endsWith("javaw.exe")) {
            return javaPath;
        }
        Path javaw = Path.of(javaPath).resolveSibling("javaw.exe");
        return Files.isRegularFile(javaw) ? javaw.toString() : javaPath;
    }
}
