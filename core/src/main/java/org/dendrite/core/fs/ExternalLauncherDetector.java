package org.dendrite.core.fs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 探测本机其它启动器的数据目录，供「导入现有游戏目录」使用。
 *
 * <p><b>只读目录结构，不解析也别指望解析它们的账号数据</b>。这是刻意的边界：
 * HMCL / Prism 的内部 JSON 在版本之间反复变，凭猜测去读只会导入一半错的东西；
 * 而它们存的令牌格式各异（可能带自己的加密），碰那些等于越界。
 * 所以这里只做一件有把握的事：**把它们管理的 `.minecraft` 目录找出来**，
 * 用户确认后加入我们自己的游戏目录清单（见 {@code AddGameDirectory}）。
 *
 * <p>识别方式是公开的目录约定，不依赖任何版本的私有字段：
 * <ul>
 *   <li>HMCL：数据根（{@code ~/.hmcl} 等）下的 {@code instances/<name>/.minecraft}、
 *       以及数据根旁的 {@code .minecraft}；</li>
 *   <li>Prism / MultiMC：{@code <root>/instances/<name>/minecraft}；</li>
 *   <li>官方启动器：{@code %APPDATA%\.minecraft}（同时也是我们的平台默认目录）。</li>
 * </ul>
 */
public final class ExternalLauncherDetector {

    private static final Logger LOG = LoggerFactory.getLogger(ExternalLauncherDetector.class);

    /** 一个被探测到的外部启动器。 */
    public record Launcher(
            String kind,
            String root,
            boolean exists,
            List<String> gameDirectories,
            int instanceCount,
            String note) {
    }

    private ExternalLauncherDetector() {
    }

    /** 探测所有已知外部启动器（顺序固定，便于界面稳定显示）。 */
    public static List<Launcher> detect() {
        List<Launcher> found = new ArrayList<>();
        for (Path root : hmclRoots()) {
            found.add(inspect("hmcl", root));
        }
        for (Path root : prismRoots()) {
            found.add(inspect("prism", root));
        }
        Path official = officialRoot();
        if (official != null) {
            found.add(new Launcher("official", official.toString(),
                    Files.isDirectory(official),
                    Files.isDirectory(official.resolve("versions"))
                            ? List.of(official.toAbsolutePath().normalize().toString()) : List.of(),
                    countChildren(official.resolve("versions")),
                    "官方启动器的标准位置；它同时是本启动器的平台默认游戏目录。"));
        }
        return found;
    }

    /** HMCL 的数据根候选（存在的才会被界面展示）。 */
    static List<Path> hmclRoots() {
        String home = System.getProperty("user.home", ".");
        String appData = System.getenv("APPDATA");
        Set<Path> roots = new LinkedHashSet<>();
        // HMCL 的默认数据根是三平台统一的 ~/.hmcl
        roots.add(Path.of(home, ".hmcl"));
        if (appData != null && !appData.isBlank()) {
            roots.add(Path.of(appData, "hmcl"));
            roots.add(Path.of(appData, ".hmcl"));
        }
        return List.copyOf(roots);
    }

    /** Prism / MultiMC 的数据根候选。 */
    static List<Path> prismRoots() {
        String appData = System.getenv("APPDATA");
        String home = System.getProperty("user.home", ".");
        Set<Path> roots = new LinkedHashSet<>();
        if (appData != null && !appData.isBlank()) {
            roots.add(Path.of(appData, "PrismLauncher"));
            roots.add(Path.of(appData, "MultiMC"));
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("mac")) {
            roots.add(Path.of(home, "Library", "Application Support", "PrismLauncher"));
        } else if (!os.contains("win")) {
            roots.add(Path.of(home, ".local", "share", "PrismLauncher"));
        }
        return List.copyOf(roots);
    }

    private static Path officialRoot() {
        String appData = System.getenv("APPDATA");
        String home = System.getProperty("user.home", ".");
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            Path base = appData != null && !appData.isBlank()
                    ? Path.of(appData) : Path.of(home, "AppData", "Roaming");
            return base.resolve(".minecraft").toAbsolutePath().normalize();
        }
        if (os.contains("mac")) {
            return Path.of(home, "Library", "Application Support", "minecraft")
                    .toAbsolutePath().normalize();
        }
        return Path.of(home, ".minecraft").toAbsolutePath().normalize();
    }

    /** 检查一个数据根，按启动器类型找它管理的游戏目录。 */
    static Launcher inspect(String kind, Path root) {
        boolean exists = Files.isDirectory(root);
        List<String> gameDirectories = new ArrayList<>();
        int instanceCount = 0;
        if (exists) {
            Path instances = root.resolve("instances");
            instanceCount = countChildren(instances);
            if (Files.isDirectory(instances)) {
                try (var stream = Files.list(instances)) {
                    stream.filter(Files::isDirectory).forEach(instance -> {
                        // HMCL 实例里是 .minecraft，Prism/MultiMC 是 minecraft
                        Path hmclLike = instance.resolve(".minecraft");
                        Path prismLike = instance.resolve("minecraft");
                        if (Files.isDirectory(hmclLike)) {
                            gameDirectories.add(hmclLike.toAbsolutePath().normalize().toString());
                        } else if (Files.isDirectory(prismLike)) {
                            gameDirectories.add(prismLike.toAbsolutePath().normalize().toString());
                        }
                    });
                } catch (IOException e) {
                    LOG.warn("枚举 {} 的实例目录失败：{}", root, e.toString());
                }
            }
            // 有些用户直接把版本放在数据根下的 .minecraft
            Path adjacent = root.resolve(".minecraft");
            if (Files.isDirectory(adjacent.resolve("versions"))) {
                gameDirectories.add(adjacent.toAbsolutePath().normalize().toString());
            }
        }
        String note = switch (kind) {
            case "hmcl" -> "只读取目录结构（instances/*/.minecraft）；不解析、不导入 HMCL 的账号与令牌。";
            case "prism" -> "只读取目录结构（instances/*/minecraft）；不解析 Prism 的实例配置。";
            default -> "官方启动器的标准位置。";
        };
        return new Launcher(kind, root.toAbsolutePath().normalize().toString(), exists,
                List.copyOf(gameDirectories), instanceCount, note);
    }

    private static int countChildren(Path dir) {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        try (var stream = Files.list(dir)) {
            return (int) stream.filter(Files::isDirectory).count();
        } catch (IOException e) {
            return 0;
        }
    }
}
