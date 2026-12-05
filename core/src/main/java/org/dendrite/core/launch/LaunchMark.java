package org.dendrite.core.launch;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 一次启动的「标记」。
 *
 * <p>与 {@link LauncherBrand}（署名，回答"谁启动的"）互补：标记回答"是哪一次启动"。
 * 每次拉起游戏都会生成唯一 sessionId，并同时写进
 * <ul>
 *   <li><b>JVM 参数</b>（{@code -Ddendrite.launcher.session=...}）：进程级可见，
 *       可以从 {@link ProcessHandle.Info#arguments()} 反查；</li>
 *   <li><b>环境变量</b>（{@code DENDRITE_LAUNCH_ID}）：即使 JVM 参数被包装脚本改掉，
 *       环境变量通常仍会继承下来。</li>
 * </ul>
 *
 * <p>用途：识别"这个游戏进程是不是我们拉起的"——用于已运行检测、孤儿进程清理，
 * 以及崩溃报告归因。
 */
public record LaunchMark(String sessionId, String instanceId, String versionId) {

    private static final Logger LOG = LoggerFactory.getLogger(LaunchMark.class);

    /** JVM 参数前缀（与署名一起使用，独立命名空间避免与他人冲突）。 */
    public static final String PROP_PREFIX = "dendrite.launcher.";
    public static final String PROP_SESSION = PROP_PREFIX + "session";
    public static final String PROP_INSTANCE = PROP_PREFIX + "instance";
    public static final String PROP_BRAND = PROP_PREFIX + "brand";
    public static final String PROP_VERSION = PROP_PREFIX + "version";
    public static final String PROP_SIGNATURE = PROP_PREFIX + "signature";

    /** 环境变量名。 */
    public static final String ENV_SESSION = "DENDRITE_LAUNCH_ID";
    public static final String ENV_BRAND = "DENDRITE_LAUNCH_BRAND";

    public LaunchMark {
        if (sessionId == null || sessionId.isBlank()) {
            throw new IllegalArgumentException("启动标记缺少 sessionId");
        }
    }

    /** 为一次启动生成标记。 */
    public static LaunchMark create(String instanceId, String versionId) {
        return new LaunchMark(
                java.util.UUID.randomUUID().toString(),
                instanceId == null ? "" : instanceId,
                versionId == null ? "" : versionId);
    }

    /**
     * 要追加到 JVM 参数列表里的署名与标记。
     *
     * <p>顺序稳定，便于日志比对与测试断言。
     */
    public List<String> jvmProperties() {
        Map<String, String> properties = new LinkedHashMap<>();
        properties.put(PROP_BRAND, LauncherBrand.NAME);
        properties.put(PROP_VERSION, LauncherBrand.VERSION);
        properties.put(PROP_SIGNATURE, LauncherBrand.SIGNATURE);
        properties.put(PROP_SESSION, sessionId);
        if (!instanceId.isBlank()) {
            properties.put(PROP_INSTANCE, instanceId);
        }
        return properties.entrySet().stream()
                .map(entry -> "-D" + entry.getKey() + "=" + entry.getValue())
                .toList();
    }

    /** 要注入子进程的环境变量。 */
    public Map<String, String> envVars() {
        return Map.of(
                ENV_SESSION, sessionId,
                ENV_BRAND, LauncherBrand.NAME);
    }

    // ------------------------------------------------------------------
    //  进程反查
    // ------------------------------------------------------------------

    /**
     * 判断某个进程是否由本次启动拉起（按 sessionId 匹配 JVM 参数或命令行）。
     */
    public boolean matches(ProcessHandle handle) {
        ProcessHandle.Info info = handle.info();
        String needle = "-D" + PROP_SESSION + "=" + sessionId;

        boolean byArgs = info.arguments()
                .map(args -> List.of(args).contains(needle))
                .orElse(false);
        if (byArgs) {
            return true;
        }
        // 回退判定：有些封装方式会改写参数数组，但命令行文本里通常仍能看到
        return info.commandLine()
                .map(cmd -> cmd.contains(PROP_SESSION + "=" + sessionId))
                .orElse(false);
    }

    /**
     * 扫描本机所有「由 Dendrite Launcher 拉起」的游戏进程。
     *
     * <p>用于「已经有一个实例在跑」的检测与孤儿进程清理。
     */
    public static List<ProcessHandle> findLaunchedByUs() {
        String marker = "-D" + PROP_SESSION + "=";
        return ProcessHandle.allProcesses()
                .filter(handle -> handle.info().arguments()
                        .map(args -> {
                            for (String arg : args) {
                                if (arg == null) {
                                    continue;
                                }
                                if (arg.startsWith(marker)) {
                                    return true;
                                }
                            }
                            return false;
                        })
                        .orElse(false))
                .toList();
    }

    /** 从进程参数里取出 sessionId（找不到返回 empty）。 */
    public static Optional<String> sessionOf(ProcessHandle handle) {
        String marker = "-D" + PROP_SESSION + "=";
        return handle.info().arguments()
                .flatMap(args -> {
                    for (String arg : args) {
                        if (arg != null && arg.startsWith(marker)) {
                            return Optional.of(arg.substring(marker.length()));
                        }
                    }
                    return Optional.empty();
                });
    }

    /** 日志里展示的短形式。 */
    public String shortForm() {
        String shortSession = sessionId.length() > 8 ? sessionId.substring(0, 8) : sessionId;
        return String.format(Locale.ROOT, "%s@%s", versionId == null || versionId.isBlank()
                ? instanceId : versionId, shortSession);
    }

    /** 启动时记一笔，便于事后对齐日志。 */
    public void log() {
        LOG.info("启动标记：{}（署名 {}）", shortForm(), LauncherBrand.describe());
    }
}
