package org.dendrite.core.fs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * 「游戏目录」——即 Minecraft 的 {@code .minecraft}。
 *
 * <p>本项目刻意把它与**启动器配置目录**分开，与 HMCL 的做法一致：
 * <ul>
 *   <li>配置目录放启动器自己的东西（config.json、账号、日志、锁文件）；</li>
 *   <li>游戏目录放标准 Minecraft 结构，用户可以在设置里改到任意位置。</li>
 * </ul>
 *
 * <p>默认位置（与官方启动器 / HMCL 一致，便于复用玩家已有的整合包）：
 * <ul>
 *   <li>Windows：{@code %APPDATA%\.minecraft}</li>
 *   <li>macOS：{@code ~/Library/Application Support/minecraft}</li>
 *   <li>Linux：{@code ~/.minecraft}</li>
 * </ul>
 *
 * <p>目录结构遵循 Minecraft 官方规范：
 * <pre>
 * &lt;game&gt;/
 * ├── versions/&lt;id&gt;/&lt;id&gt;.json / &lt;id&gt;.jar / &lt;id&gt;-natives/
 * ├── libraries/
 * ├── assets/{indexes,objects}/
 * ├── mods/ config/ saves/ resourcepacks/ shaderpacks/ logs/ crash-reports/
 * └── options.txt
 * </pre>
 *
 * <p>版本隔离（对标 HMCL 的「版本隔离」）：隔离模式下把 {@code mods/config/saves}
 * 放到 {@code versions/<id>/} 里面，多实例互不干扰。
 */
public final class GameDirectory {

    private static final Logger LOG = LoggerFactory.getLogger(GameDirectory.class);

    /** 版本隔离模式。 */
    public enum Isolation {
        /** 所有版本共用一份 mods/config/saves。 */
        SHARED,
        /** 每个版本各自独立（mods/config/saves 位于 versions/&lt;id&gt;/ 内）。 */
        ISOLATED;

        public static Isolation parse(String value) {
            return "isolated".equalsIgnoreCase(value) ? ISOLATED : SHARED;
        }
    }

    private final Path root;

    private GameDirectory(Path root) {
        this.root = root;
    }

    public static GameDirectory of(Path root) {
        return new GameDirectory(root.toAbsolutePath().normalize());
    }

    /**
     * 解析游戏目录，优先级：
     * <ol>
     *   <li>环境变量 {@code DENDRITE_GAME_DIR}（便于测试与脚本覆盖）</li>
     *   <li>配置目录里 config.json 的 {@code gameDirectory}</li>
     *   <li>平台默认 {@code .minecraft}</li>
     * </ol>
     *
     * @param configDir 启动器配置目录
     * @param config    已加载的启动器配置
     */
    public static GameDirectory resolve(Path configDir, LauncherConfig config) {
        return resolve(configDir, config, System.getenv());
    }

    /** 注入环境快照，供离线测试独立验证优先级，避免受安全测试目录覆盖影响。 */
    static GameDirectory resolve(Path configDir, LauncherConfig config, java.util.Map<String, String> environment) {
        String fromEnv = environment.get("DENDRITE_GAME_DIR");
        if (fromEnv == null || fromEnv.isBlank()) {
            // 改名兼容：旧脚本里可能还是 AETHER_GAME_DIR
            fromEnv = environment.get("AETHER_GAME_DIR");
            if (fromEnv != null && !fromEnv.isBlank()) {
                LOG.warn("检测到旧环境变量 AETHER_GAME_DIR（启动器已改名），本次沿用；"
                        + "建议改成 DENDRITE_GAME_DIR");
            }
        }
        if (fromEnv != null && !fromEnv.isBlank()) {
            LOG.info("游戏目录来自环境变量：{}", fromEnv);
            return of(Path.of(fromEnv.trim()));
        }

        if (config != null && config.gameDirectory() != null) {
            Path configured = Path.of(config.gameDirectory());
            LOG.info("游戏目录来自配置文件：{}", configured);
            return of(configured);
        }

        Path fallback = defaultRoot(configDir, config);
        LOG.info("游戏目录使用平台默认值：{}", fallback);
        return of(fallback);
    }

    /** 平台默认的 `.minecraft` 位置。便携模式下放在程序目录旁边。 */
    public static Path defaultRoot(Path configDir, LauncherConfig config) {
        if (config != null && config.portable()) {
            // 便携模式：游戏目录跟随程序，保持"整个启动器可拷走"的语义
            return configDir.getParent() != null
                    ? configDir.getParent().resolve(".minecraft")
                    : configDir.resolve(".minecraft");
        }

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", ".");

        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            Path base = appData != null && !appData.isBlank()
                    ? Path.of(appData)
                    : Path.of(home, "AppData", "Roaming");
            return base.resolve(".minecraft").toAbsolutePath().normalize();
        }
        if (os.contains("mac")) {
            // 官方启动器在 macOS 上用的是 Application Support/minecraft（无点号）
            return Path.of(home, "Library", "Application Support", "minecraft")
                    .toAbsolutePath().normalize();
        }
        return Path.of(home, ".minecraft").toAbsolutePath().normalize();
    }

    // ------------------------------------------------------------------
    //  标准结构
    // ------------------------------------------------------------------

    public Path root() {
        return root;
    }

    public Path versionsDir() {
        return root.resolve("versions");
    }

    public Path librariesDir() {
        return root.resolve("libraries");
    }

    public Path assetsDir() {
        return root.resolve("assets");
    }

    public Path assetIndexesDir() {
        return assetsDir().resolve("indexes");
    }

    public Path assetObjectsDir() {
        return assetsDir().resolve("objects");
    }

    /** 某个版本的目录：{@code versions/<id>}。 */
    public Path versionDir(String versionId) {
        requireId(versionId);
        return versionsDir().resolve(versionId);
    }

    /** 版本 JSON：{@code versions/<id>/<id>.json}。 */
    public Path versionJson(String versionId) {
        return versionDir(versionId).resolve(versionId + ".json");
    }

    /** 版本本体 jar：{@code versions/<id>/<id>.jar}。 */
    public Path versionJar(String versionId) {
        return versionDir(versionId).resolve(versionId + ".jar");
    }

    /** 解压出来的本地库目录。 */
    public Path nativesDir(String versionId) {
        requireId(versionId);
        return versionDir(versionId).resolve(versionId + "-natives");
    }

    /**
     * 实例的「工作目录」——用于放 mods/config/saves 等可变数据。
     *
     * <ul>
     *   <li>隔离模式：{@code versions/<id>}</li>
     *   <li>共享模式：游戏目录根</li>
     * </ul>
     *
     * <p>版本 ID 为空时退回游戏目录根：启动阶段还没有「当前版本」，
     * 此时只需要把共享骨架建好（见 {@link #ensureLayout}）。
     */
    public Path instanceDataDir(String versionId, Isolation isolation) {
        if (isolation == Isolation.ISOLATED && versionId != null && !versionId.isBlank()) {
            return versionDir(versionId);
        }
        return root;
    }

    public Path modsDir(String versionId, Isolation isolation) {
        return instanceDataDir(versionId, isolation).resolve("mods");
    }

    public Path configDir(String versionId, Isolation isolation) {
        return instanceDataDir(versionId, isolation).resolve("config");
    }

    public Path savesDir(String versionId, Isolation isolation) {
        return instanceDataDir(versionId, isolation).resolve("saves");
    }

    public Path resourcePacksDir(String versionId, Isolation isolation) {
        return instanceDataDir(versionId, isolation).resolve("resourcepacks");
    }

    public Path shaderPacksDir(String versionId, Isolation isolation) {
        return instanceDataDir(versionId, isolation).resolve("shaderpacks");
    }

    /**
     * 崩溃诊断要看的 crash-reports 目录。
     *
     * <p>Minecraft 始终把崩溃报告写到「游戏目录/crash-reports」，
     * 隔离模式下工作目录是 {@code versions/<id>}，因此以它为准。
     */
    public Path crashReportsDir(String versionId, Isolation isolation) {
        return instanceDataDir(versionId, isolation).resolve("crash-reports");
    }

    public Path logsDir(String versionId, Isolation isolation) {
        return instanceDataDir(versionId, isolation).resolve("logs");
    }

    /** 列出已安装的版本（按目录名排序）。 */
    public List<String> installedVersions() {
        Path dir = versionsDir();
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (var stream = Files.list(dir)) {
            return stream.filter(Files::isDirectory)
                    .filter(path -> Files.isRegularFile(path.resolve(path.getFileName() + ".json")))
                    .map(path -> path.getFileName().toString())
                    .sorted()
                    .toList();
        } catch (IOException e) {
            LOG.warn("读取版本目录失败：{}", dir, e);
            return List.of();
        }
    }

    /**
     * 建好标准目录骨架。首次启动或切换游戏目录后调用，避免装机时零散地
     * {@code createDirectories} 到处写。
     */
    public void ensureLayout(String versionId, Isolation isolation) throws IOException {
        Files.createDirectories(versionsDir());
        Files.createDirectories(librariesDir());
        Files.createDirectories(assetIndexesDir());
        Files.createDirectories(assetObjectsDir());

        Path dataDir = instanceDataDir(versionId, isolation);
        for (String name : List.of("mods", "config", "saves", "resourcepacks",
                "shaderpacks", "logs", "crash-reports")) {
            Files.createDirectories(dataDir.resolve(name));
        }
        if (versionId != null && !versionId.isBlank()) {
            Files.createDirectories(versionDir(versionId));
            Files.createDirectories(nativesDir(versionId));
        }
    }

    private static void requireId(String versionId) {
        if (versionId == null || versionId.isBlank()) {
            throw new IllegalArgumentException("版本 ID 不能为空");
        }
        // 防目录穿越：版本 ID 会直接拼进路径
        if (versionId.contains("..") || versionId.contains("/") || versionId.contains("\\")) {
            throw new IllegalArgumentException("非法的版本 ID：" + versionId);
        }
    }

    @Override
    public String toString() {
        return "GameDirectory[" + root + "]";
    }
}
