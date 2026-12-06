package org.dendrite.core.fs;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/**
 * 启动器自身配置（存放在**配置目录**里，与游戏目录分离）。
 *
 * <p>当前只有一个真正需要持久化的项：{@link #gameDirectory()}，即用户可以把
 * 「游戏目录」指到任意位置（对标 HMCL 的可切换游戏文件夹）。其它字段留作扩展。
 */
public final class LauncherConfig {

    private static final Logger LOG = LoggerFactory.getLogger(LauncherConfig.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "config.json";

    /** 游戏目录的自定义路径；null 表示使用平台默认值。 */
    private String gameDirectory;

    /** 默认启动内存（MB），0 表示由实例/UI 决定。 */
    private int defaultMaxMemoryMb;

    /**
     * CurseForge 官方 API Key（可选）。
     *
     * <p>留空时走免 Key 的镜像端点（`mod.mcimirror.top/curseforge`），
     * 它可以直接搜、列文件、下载，只是内容相对官方可能有延迟。
     * 配了 Key 就优先官方源（更新更及时），失败再回退镜像。
     *
     * <p>也可用环境变量 {@code DENDRITE_CURSEFORGE_KEY} 覆盖（便于临时调试，不必改文件）。
     */
    private String curseforgeApiKey;

    /** 出站 HTTP 代理（可选），例如 {@code http://127.0.0.1:7897} 或 {@code socks5://127.0.0.1:1080}。
     *
     * <p>环境变量 {@code DENDRITE_HTTP_PROXY} / {@code HTTPS_PROXY} 与系统属性
     * {@code -Ddendrite.httpProxy} 的优先级都高于它，详见
     * {@link org.dendrite.core.download.NetworkPolicy}。写 {@code none} 表示显式直连。
     */
    private String httpProxy;

    /**
     * 微软登录用的自建 Azure 应用 client id；空 = 未配置（此时微软登录不可用）。
     *
     * <p>环境变量 {@code DENDRITE_MS_CLIENT_ID} 可以覆盖/补充它，见
     * {@link #effectiveMicrosoftClientId()}。
     */
    private String microsoftClientId;

    /** 新实例默认隔离策略："isolated" / "shared"；空 = isolated。 */
    private String defaultIsolation;

    /** 新实例默认窗口尺寸；0 = 用缺省 854×480。 */
    private int defaultWindowWidth;
    private int defaultWindowHeight;

    /** 新实例默认额外 JVM / 游戏参数（每项一条）。 */
    private List<String> defaultExtraJvmArgs = new ArrayList<>();
    private List<String> defaultExtraGameArgs = new ArrayList<>();

    /**
     * **全局默认 Java**：java 可执行文件绝对路径；null/空 = 未设置（自动选择）。
     *
     * <p>为什么存在这里而不是实例里：它是「这台机器上默认用哪个 Java」的启动器级设置，
     * 与实例无关。实例自己的 {@code javaPath} 仍然优先于它；实例没指定时才回退到这里，
     * 再没有才按目标游戏版本自动挑选（见 {@code JavaPathResolver}）。
     */
    private String defaultJavaPath;

    /**
     * 用户登记过的**其它**游戏目录（当前生效的那个仍存在 {@link #gameDirectory}）。
     *
     * <p>为什么要单独存一份：列表是"我有哪些 .minecraft 可用"的清单，切换只是改指针。
     * 如果只存指针，用户每次切换都得重新输一遍路径。
     */
    private List<String> gameDirectories = new ArrayList<>();

    /** 缺省内存（没有配置时用这个，跟旧行为一致）。 */
    public static final int FALLBACK_MAX_MEMORY_MB = 2048;
    public static final int FALLBACK_WINDOW_WIDTH = 854;
    public static final int FALLBACK_WINDOW_HEIGHT = 480;

    /** 允许的取值区间：内存 256～65536 MB，窗口边 320～7680。 */
    public static final int MIN_MEMORY_MB = 256;
    public static final int MAX_MEMORY_MB = 65536;
    public static final int MIN_WINDOW_SIDE = 320;
    public static final int MAX_WINDOW_SIDE = 7680;

    /**
     * 「新实例默认值」的生效形态。
     *
     * <p>为什么要有这个 record：配置里可能缺项或越界（手写 config.json、旧版本文件），
     * 直接拿来用会让实例带着 0 MB 内存或 0×0 窗口启动。收敛逻辑只写一处，创建/克隆/展示都读它。
     */
    public record InstanceDefaults(
            int maxMemoryMb,
            boolean isolated,
            int windowWidth,
            int windowHeight,
            List<String> extraJvmArgs,
            List<String> extraGameArgs) {
    }

    /** 是否为便携模式（由启动时探测得到，不写入配置）。 */
    private transient boolean portable;

    public LauncherConfig() {
    }

    public static LauncherConfig defaults() {
        return new LauncherConfig();
    }

    /** 从配置目录加载；文件不存在或损坏时返回默认配置（不抛异常）。 */
    public static LauncherConfig load(Path configDir) {
        Path file = configDir.resolve(FILE_NAME);
        if (!Files.isRegularFile(file)) {
            return defaults();
        }
        try {
            LauncherConfig loaded = GSON.fromJson(
                    Files.readString(file, StandardCharsets.UTF_8), LauncherConfig.class);
            return loaded == null ? defaults() : loaded;
        } catch (IOException | JsonSyntaxException e) {
            LOG.warn("读取启动器配置失败，将使用默认配置：{}（{}）", file, e.toString());
            return defaults();
        }
    }

    /** 原子写入配置目录。 */
    public void save(Path configDir) throws IOException {
        Files.createDirectories(configDir);
        Path file = configDir.resolve(FILE_NAME);
        Path tmp = configDir.resolve(FILE_NAME + ".tmp");
        Files.writeString(tmp, GSON.toJson(this), StandardCharsets.UTF_8);
        Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        LOG.debug("已写入启动器配置：{}", file);
    }

    public String gameDirectory() {
        return gameDirectory;
    }

    public void setGameDirectory(String gameDirectory) {
        this.gameDirectory = (gameDirectory == null || gameDirectory.isBlank())
                ? null : gameDirectory.trim();
    }

    // ------------------------------------------------------------------
    //  游戏目录清单
    // ------------------------------------------------------------------

    /** 已登记的其它游戏目录（不含当前生效目录；已去重，保持登记顺序）。 */
    public List<String> gameDirectories() {
        return gameDirectories == null ? List.of() : List.copyOf(gameDirectories);
    }

    /**
     * 登记一个游戏目录。
     *
     * <p>幂等：已登记或正好是当前生效目录时不重复添加、也不报错。
     *
     * @return true 表示确实新增了一条
     */
    public boolean addGameDirectory(String path) {
        String normalized = normalizeGameDirectory(path);
        if (normalized == null) {
            throw new IllegalArgumentException("游戏目录不能为空");
        }
        if (normalized.equals(gameDirectory)) {
            return false;
        }
        if (gameDirectories == null) {
            gameDirectories = new ArrayList<>();
        }
        for (String existing : gameDirectories) {
            if (normalized.equalsIgnoreCase(existing)) {
                return false;
            }
        }
        gameDirectories.add(normalized);
        return true;
    }

    /**
     * 从清单里移除一个目录。
     *
     * <p>当前生效目录不能这样移除——那等于"删掉正在用的目录"，应由切换操作完成。
     *
     * @return true 表示确实删掉了一条
     * @throws IllegalArgumentException 试图移除当前生效目录
     */
    public boolean removeGameDirectory(String path) {
        String normalized = normalizeGameDirectory(path);
        if (normalized == null) {
            return false;
        }
        if (normalized.equalsIgnoreCase(gameDirectory)) {
            throw new IllegalArgumentException("不能移除当前生效的游戏目录，请先切换到别的目录");
        }
        if (gameDirectories == null) {
            return false;
        }
        boolean removed = gameDirectories.removeIf(existing -> existing.equalsIgnoreCase(normalized));
        return removed;
    }

    /** 路径规范化：去空白、转绝对路径、去掉末尾分隔符；空串返回 null。 */
    public static String normalizeGameDirectory(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        return Path.of(path.trim()).toAbsolutePath().normalize().toString();
    }

    public int defaultMaxMemoryMb() {
        return defaultMaxMemoryMb;
    }

    public void setDefaultMaxMemoryMb(int defaultMaxMemoryMb) {
        this.defaultMaxMemoryMb = Math.max(0, defaultMaxMemoryMb);
    }

    /**
     * 生效的 CurseForge API Key。
     *
     * <p>优先级：环境变量 {@code DENDRITE_CURSEFORGE_KEY} > 配置文件。两者都没有时返回空串，
     * 表示只能走免 Key 的镜像端点。
     */
    public String effectiveCurseforgeApiKey() {
        String fromEnv = System.getenv("DENDRITE_CURSEFORGE_KEY");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv.trim();
        }
        return curseforgeApiKey == null ? "" : curseforgeApiKey.trim();
    }

    public String curseforgeApiKey() {
        return curseforgeApiKey;
    }

    public void setCurseforgeApiKey(String curseforgeApiKey) {
        this.curseforgeApiKey = (curseforgeApiKey == null || curseforgeApiKey.isBlank())
                ? null : curseforgeApiKey.trim();
    }

    public boolean portable() {
        return portable;
    }

    // ------------------------------------------------------------------
    //  新实例默认值
    // ------------------------------------------------------------------

    /** 生效的新实例默认值（越界/缺失已收敛，可直接用于创建实例）。 */
    public InstanceDefaults instanceDefaults() {
        int memory = defaultMaxMemoryMb > 0 ? defaultMaxMemoryMb : FALLBACK_MAX_MEMORY_MB;
        int width = defaultWindowWidth > 0 ? defaultWindowWidth : FALLBACK_WINDOW_WIDTH;
        int height = defaultWindowHeight > 0 ? defaultWindowHeight : FALLBACK_WINDOW_HEIGHT;
        return new InstanceDefaults(
                clamp(memory, MIN_MEMORY_MB, MAX_MEMORY_MB),
                !"shared".equalsIgnoreCase(trimmed(defaultIsolation)),
                clamp(width, MIN_WINDOW_SIDE, MAX_WINDOW_SIDE),
                clamp(height, MIN_WINDOW_SIDE, MAX_WINDOW_SIDE),
                cleanArgs(defaultExtraJvmArgs),
                cleanArgs(defaultExtraGameArgs));
    }

    /**
     * 写入新实例默认值。
     *
     * <p>全量提交语义：提交什么就存什么（越界会被收敛），不做"只改一项"的增量语义——
     * 增量语义在跨进程协议里最容易出现"清不掉"的诡异状态。
     *
     * @throws IllegalArgumentException 取值明显非法（非空 isolation 不认识、参数太多）
     */
    public void applyInstanceDefaults(InstanceDefaults defaults) {
        if (defaults == null) {
            throw new IllegalArgumentException("默认值不能为空");
        }
        if (defaults.extraJvmArgs().size() > 200 || defaults.extraGameArgs().size() > 200) {
            throw new IllegalArgumentException("额外参数条目过多（上限 200 条）");
        }
        this.defaultMaxMemoryMb = clamp(defaults.maxMemoryMb(), MIN_MEMORY_MB, MAX_MEMORY_MB);
        this.defaultIsolation = defaults.isolated() ? "isolated" : "shared";
        this.defaultWindowWidth = clamp(defaults.windowWidth(), MIN_WINDOW_SIDE, MAX_WINDOW_SIDE);
        this.defaultWindowHeight = clamp(defaults.windowHeight(), MIN_WINDOW_SIDE, MAX_WINDOW_SIDE);
        this.defaultExtraJvmArgs = cleanArgs(defaults.extraJvmArgs());
        this.defaultExtraGameArgs = cleanArgs(defaults.extraGameArgs());
    }

    // ------------------------------------------------------------------
    //  全局默认 Java
    // ------------------------------------------------------------------

    /** 全局默认 Java 路径；未设置时返回空串（表示自动选择）。 */
    public String defaultJavaPath() {
        return defaultJavaPath == null ? "" : defaultJavaPath;
    }

    /**
     * 设置全局默认 Java。
     *
     * <p>空串/null 等价于清除，恢复「自动选择」；非空时裁剪首尾空白后原样保存。
     * 这里不校验文件是否存在：选择动作来自 UI 的已扫描运行时列表，而 Core 侧
     * 校验文件会让"Java 在可移动磁盘上"这类场景保存失败。启动时会如实记录用了哪个来源。
     */
    public void setDefaultJavaPath(String defaultJavaPath) {
        this.defaultJavaPath = (defaultJavaPath == null || defaultJavaPath.isBlank())
                ? null : defaultJavaPath.trim();
    }

    /** 清空全局默认 Java（显式语义，等价于 {@code setDefaultJavaPath("")}）。 */
    public void clearDefaultJavaPath() {
        this.defaultJavaPath = null;
    }

    private static int clamp(int value, int min, int max) {
        return Math.min(max, Math.max(min, value));
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim().toLowerCase(java.util.Locale.ROOT);
    }

    /** 去掉空行与首尾空白，保持顺序；null 视为空列表。 */
    private static List<String> cleanArgs(List<String> args) {
        if (args == null) {
            return new ArrayList<>();
        }
        List<String> cleaned = new ArrayList<>(args.size());
        for (String arg : args) {
            if (arg != null && !arg.isBlank()) {
                cleaned.add(arg.trim());
            }
        }
        return cleaned;
    }

    public String httpProxy() {
        return httpProxy;
    }

    public void setHttpProxy(String httpProxy) {
        this.httpProxy = (httpProxy == null || httpProxy.isBlank()) ? null : httpProxy.trim();
    }

    /**
     * 微软登录用的 Azure 应用 client id（公共客户端）。
     *
     * <p>为什么必须由用户自己注册：微软现在会拦截"借用别家启动器 client id +
     * 手动粘贴授权码"的旧做法（授权后停在警告页）。标准 OAuth 需要应用自己的
     * client id，而把别人的 id 内置进产品既不稳定也不合规。
     */
    public String microsoftClientId() {
        return microsoftClientId;
    }

    public void setMicrosoftClientId(String microsoftClientId) {
        this.microsoftClientId = (microsoftClientId == null || microsoftClientId.isBlank())
                ? null : microsoftClientId.trim();
    }

    /** 环境变量名：不想改配置文件的人可以用它。 */
    public static final String MS_CLIENT_ID_ENV = "DENDRITE_MS_CLIENT_ID";

    /** 实际生效的 client id：配置文件 > 环境变量 > 空（未配置）。 */
    public String effectiveMicrosoftClientId() {
        if (microsoftClientId != null && !microsoftClientId.isBlank()) {
            return microsoftClientId.trim();
        }
        String env = System.getenv(MS_CLIENT_ID_ENV);
        return env == null || env.isBlank() ? "" : env.trim();
    }

    /** 生效来源："config" / "env:DENDRITE_MS_CLIENT_ID" / "none"。 */
    public String microsoftClientIdSource() {
        if (microsoftClientId != null && !microsoftClientId.isBlank()) {
            return "config";
        }
        String env = System.getenv(MS_CLIENT_ID_ENV);
        return env == null || env.isBlank() ? "none" : "env:" + MS_CLIENT_ID_ENV;
    }

    /**
     * Azure 应用 ID 的形态校验：必须是 GUID。
     *
     * <p>只做形态校验不做联网校验——联网校验要打微软的端点，而填错时对方只会回
     * 一个含糊的 AADSTS，不如先把明显的笔误挡在本地。
     */
    public static boolean isValidMicrosoftClientId(String value) {
        if (value == null) {
            return false;
        }
        return value.trim().matches(
                "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    }

    /** 由启动阶段探测后注入；不写入配置文件（每次启动重新探测）。 */
    public void markPortable(boolean portable) {
        this.portable = portable;
    }
}
