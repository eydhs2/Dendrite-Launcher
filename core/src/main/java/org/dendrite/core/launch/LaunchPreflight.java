package org.dendrite.core.launch;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.install.GameFilesVerifier;
import org.dendrite.core.java.JavaRuntimeInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * 启动前自检。
 *
 * <p>目标：**在拉起 JVM 之前**把"必然崩溃"的情况识别出来，给用户一句能照做的话，
 * 而不是让游戏闪退后只留下一句"游戏退出码 1"。
 *
 * <p>实测来源（26.4 崩溃现场）：安装器静默跳过了 5044/5404 个资源对象，安装仍显示成功；
 * 点启动后游戏在资源重载阶段抛
 * {@code java.nio.file.NoSuchFileException: assets/objects/47/4795…}，
 * 玩家看到的就是"一启动就崩，根本玩不成"。
 *
 * <p>检查项（缺任何一项都给出中文原因）：
 * <ol>
 *   <li>Java 可执行文件存在，且主版本满足版本 JSON 的 {@code javaVersion.majorVersion}；</li>
 *   <li>版本本体 {@code .jar} 存在且非空；</li>
 *   <li>类路径上的每一个库文件都存在（安装不完整的常见表现）；</li>
 *   <li>旧式版本的 natives 已解压（现代 26.x 由游戏自行解压，不要求）；</li>
 *   <li>资源索引与资源对象齐全（缺失会在加载资源时崩溃）。</li>
 * </ol>
 */
public final class LaunchPreflight {

    private static final Logger LOG = LoggerFactory.getLogger(LaunchPreflight.class);

    /** 单条问题的机器可读代码（供 GameServiceImpl 映射到 proto ErrorCode）。 */
    public static final String CODE_JAVA_NOT_FOUND = "java-not-found";
    public static final String CODE_JAVA_UNSUPPORTED = "java-unsupported";
    public static final String CODE_VERSION_NOT_FOUND = "version-not-found";
    public static final String CODE_INSTALL_INCOMPLETE = "install-incomplete";

    /** 启动前发现的问题。 */
    public record Issue(String code, String message) {
    }

    /**
     * 自检报告。
     *
     * @param issues 阻断性问题（空表示可以启动）
     * @param notes  不阻断、但值得写进启动日志的提示
     */
    public record Report(List<Issue> issues, List<String> notes) {

        public boolean ok() {
            return issues.isEmpty();
        }

        /** 给用户看的一句话：多条问题时合并，最多三条，其余给数量。 */
        public String userMessage() {
            if (issues.isEmpty()) {
                return "";
            }
            StringBuilder text = new StringBuilder();
            int shown = 0;
            for (Issue issue : issues) {
                if (shown >= 3) {
                    text.append("；另有 ").append(issues.size() - shown).append(" 项问题");
                    break;
                }
                if (shown > 0) {
                    text.append("；");
                }
                text.append(issue.message());
                shown++;
            }
            return text.toString();
        }

        /** 日志用的一行摘要：每个问题都写全（日志不怕长）。 */
        public String logSummary() {
            List<String> parts = new ArrayList<>();
            for (Issue issue : issues) {
                parts.add("[" + issue.code() + "] " + issue.message());
            }
            return String.join(" | ", parts);
        }
    }

    private LaunchPreflight() {
    }

    /**
     * 执行自检。
     *
     * @param game        游戏目录
     * @param versionId   实际启动的版本 id（可能是实例绑定的加载器版本）
     * @param built       已构造好的启动命令
     * @param maxMemoryMb 本次分配的最大内存（仅用于提示）
     */
    public static Report check(GameDirectory game, String versionId,
                               LaunchCommandBuilder.Built built, int maxMemoryMb) {
        return check(game, versionId, built, maxMemoryMb, null);
    }

    /**
     * 执行自检（可注入 Java 主版本，供离线测试与诊断复现）。
     *
     * @param javaMajorOverride 非 null 时跳过运行 {@code java -version}，直接按该主版本判断
     */
    static Report check(GameDirectory game, String versionId,
                        LaunchCommandBuilder.Built built, int maxMemoryMb,
                        Integer javaMajorOverride) {
        List<Issue> issues = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        // ---- 1. 版本元数据 ----
        JsonObject merged;
        try {
            merged = LaunchCommandBuilder.loadMergedVersion(game.versionsDir(), versionId);
        } catch (IOException e) {
            issues.add(new Issue(CODE_VERSION_NOT_FOUND,
                    "找不到版本配置：" + versionId + "（" + e.getMessage() + "）。请在下载页重新安装该版本"));
            return new Report(List.copyOf(issues), List.copyOf(notes));
        }

        // ---- 2. Java：可执行文件存在 + 主版本足够 ----
        String javaPath = built.command().isEmpty() ? "" : built.command().get(0);
        Path javaExe = javaPath.isBlank() ? null : Path.of(javaPath);
        if (javaExe == null || !Files.isRegularFile(javaExe)) {
            issues.add(new Issue(CODE_JAVA_NOT_FOUND,
                    "找不到 Java 可执行文件：" + (javaPath.isBlank() ? "(空)" : javaPath)
                            + "。实例或全局设置里固定的 Java 可能已被移动/删除，"
                            + "请在「设置 → Java」重新选择，或改用「自动选择」"));
        } else {
            int required;
            try {
                required = LaunchCommandBuilder.requiredJavaMajor(game.versionsDir(), versionId);
            } catch (IOException e) {
                required = 0;
            }
            Integer actual = javaMajorOverride != null ? javaMajorOverride
                    : probeMajorVersion(javaExe);
            if (actual == null) {
                notes.add("无法确认 Java 主版本（" + javaPath + "），跳过版本核对");
            } else if (required > 0 && actual < required) {
                issues.add(new Issue(CODE_JAVA_UNSUPPORTED,
                        "该版本需要 Java " + required + " 或更高，当前选中的是 Java " + actual
                                + "（" + javaPath + "）。请在「设置 → Java」选择 Java " + required
                                + " 或更高版本"));
            } else if (required > 0) {
                notes.add("Java " + actual + "（要求 ≥ " + required + "）：" + javaPath);
            }
        }

        // ---- 3. 类路径与本体 jar ----
        List<Path> classpath = built.classpath();
        List<String> missingLibraries = new ArrayList<>();
        for (Path entry : classpath) {
            if (!Files.isRegularFile(entry) || sizeOf(entry) <= 0) {
                missingLibraries.add(entry.getFileName() == null
                        ? entry.toString() : entry.getFileName().toString());
            }
        }
        Path clientJar = classpath.isEmpty() ? null : classpath.get(0);
        if (clientJar == null || !Files.isRegularFile(clientJar) || sizeOf(clientJar) <= 0) {
            issues.add(new Issue(CODE_INSTALL_INCOMPLETE,
                    "找不到版本本体 .jar（" + (clientJar == null ? "未知路径" : clientJar)
                            + "），安装不完整；请在下载页重新安装该版本"));
        }
        if (!missingLibraries.isEmpty()) {
            int shown = Math.min(4, missingLibraries.size());
            issues.add(new Issue(CODE_INSTALL_INCOMPLETE,
                    "类路径缺失 " + missingLibraries.size() + " 个库文件（例如 "
                            + String.join("、", missingLibraries.subList(0, shown))
                            + "），安装不完整；请在下载页重新安装该版本"));
        }

        // ---- 4. 旧式版本的 natives 目录 ----
        if (declaresNatives(merged)) {
            Path natives = built.nativesDirectory();
            int count = countNativeLibraries(natives);
            if (count == 0) {
                issues.add(new Issue(CODE_INSTALL_INCOMPLETE,
                        "本地库（natives）未解压到 " + natives
                                + "，游戏会因找不到原生动态库而崩溃；请重新安装该版本"));
            } else {
                notes.add("natives：" + count + " 个原生库（" + natives + "）");
            }
        } else {
            notes.add("natives：该版本由游戏自行解压到 " + built.nativesDirectory()
                    + " 下的子目录，启动器无需预先解压");
        }

        // ---- 5. 资源索引 / 资源对象 ----
        GameFilesVerifier.Report files = GameFilesVerifier.verify(game, clientJar, merged);
        if (files.librariesMissing() > 0) {
            // 注意：类路径只收集"已存在的文件"，缺失的库不会出现在里面，
            // 所以必须用完整性检查的缺失列表来报，才能指出具体是哪几个库。
            issues.add(new Issue(CODE_INSTALL_INCOMPLETE,
                    "缺少 " + files.librariesMissing() + " 个库文件（例如 "
                            + String.join("、", files.missingLibraries())
                            + "），安装不完整；请在下载页重新安装该版本"));
        }
        if (files.assetsIndexMissing()) {
            issues.add(new Issue(CODE_INSTALL_INCOMPLETE,
                    "资源索引缺失（assets/indexes/" + files.assetsIndexId()
                            + ".json），游戏加载资源时会直接崩溃；请在下载页重新安装该版本"));
        } else if (files.assetsMissing() > 0) {
            String samples = String.join("、", files.missingAssetSamples());
            issues.add(new Issue(CODE_INSTALL_INCOMPLETE,
                    "资源文件缺失 " + files.assetsMissing() + "/" + files.assetsTotal()
                            + " 个（例如 " + samples + "）。这是「安装显示成功但一启动就崩」的"
                            + "典型原因：游戏会在加载资源时报 NoSuchFileException。"
                            + "请在下载页重新安装该版本（安装器会补齐缺失资源）"));
        } else if (files.assetsTotal() > 0) {
            notes.add("资源完整：" + files.assetsTotal() + " 个对象（索引 "
                    + files.assetsIndexId() + "）");
        }

        if (maxMemoryMb > 0 && maxMemoryMb < 1024) {
            notes.add("本次内存上限 " + maxMemoryMb + " MB 偏低（1.17+ 建议 ≥ 2048 MB），"
                    + "大型整合包可能内存不足");
        }

        if (issues.isEmpty()) {
            notes.add("启动前自检通过：" + GameFilesVerifier.describe(files));
        } else {
            LOG.warn("启动前自检未通过（{} 项）：{}", issues.size(), logSummary(issues));
        }
        return new Report(List.copyOf(issues), List.copyOf(notes));
    }

    /** 版本是否声明了旧式 natives（需要启动器预先解压的格式）。 */
    static boolean declaresNatives(JsonObject versionJson) {
        if (versionJson == null || !versionJson.has("libraries")) {
            return false;
        }
        for (JsonElement element : versionJson.getAsJsonArray("libraries")) {
            JsonObject library = element.getAsJsonObject();
            if (library.has("natives") && OsRules.isAllowed(library)) {
                return true;
            }
        }
        return false;
    }

    /** 统计 natives 目录里的原生库文件数（dll/so/dylib）。 */
    static int countNativeLibraries(Path nativesDir) {
        if (nativesDir == null || !Files.isDirectory(nativesDir)) {
            return 0;
        }
        try (var stream = Files.walk(nativesDir, 4)) {
            return (int) stream.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        return name.endsWith(".dll") || name.endsWith(".so") || name.endsWith(".dylib");
                    })
                    .count();
        } catch (IOException e) {
            return 0;
        }
    }

    /**
     * 探测 Java 主版本。
     *
     * <p>{@code javaw.exe} 没有控制台，{@code -version} 可能什么都不输出；因此优先用同目录的
     * {@code java.exe} 探测。探测失败返回 null（只提示、不阻断）。
     */
    static Integer probeMajorVersion(Path javaExecutable) {
        Path probe = javaExecutable;
        String name = probe.getFileName() == null ? ""
                : probe.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.equals("javaw.exe")) {
            Path console = probe.resolveSibling("java.exe");
            if (Files.isRegularFile(console)) {
                probe = console;
            }
        }
        Process process = null;
        try {
            process = new ProcessBuilder(probe.toString(), "-version")
                    .redirectErrorStream(true)
                    .start();
            String output;
            try (InputStream in = process.getInputStream()) {
                output = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            if (!process.waitFor(8, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return null;
            }
            if (process.exitValue() != 0) {
                return null;
            }
            JavaRuntimeInfo.ParsedVersion parsed = JavaRuntimeInfo.parseVersionOutput(output);
            return parsed == null ? null : parsed.majorVersion();
        } catch (IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
    }

    private static String logSummary(List<Issue> issues) {
        List<String> parts = new ArrayList<>();
        for (Issue issue : issues) {
            parts.add(issue.message());
        }
        return String.join("；", parts);
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return -1;
        }
    }
}
