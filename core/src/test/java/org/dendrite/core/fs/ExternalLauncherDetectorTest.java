package org.dendrite.core.fs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 外部启动器探测的离线回归。
 *
 * <p>这条功能的边界必须钉住：**只读目录结构**。
 * 所以测试断言"能按公开目录约定找到 .minecraft"，同时断言我们**不做**任何猜测性解析
 * （例如实例目录里没有 .minecraft/minecraft 时不会被当成游戏目录）。
 */
class ExternalLauncherDetectorTest {

    private static void mkdirs(Path... paths) throws Exception {
        for (Path path : paths) {
            Files.createDirectories(path);
        }
    }

    @Test
    void hmclInstancesExposeTheirMinecraftDirectory(@TempDir Path root) throws Exception {
        Path hmclRoot = root.resolve(".hmcl");
        mkdirs(hmclRoot.resolve("instances").resolve("MyPack").resolve(".minecraft"));
        mkdirs(hmclRoot.resolve("instances").resolve("Other").resolve(".minecraft"));

        ExternalLauncherDetector.Launcher launcher =
                ExternalLauncherDetector.inspect("hmcl", hmclRoot);

        assertTrue(launcher.exists());
        assertEquals(2, launcher.instanceCount());
        assertEquals(2, launcher.gameDirectories().size());
        assertTrue(launcher.gameDirectories().stream()
                .allMatch(path -> path.endsWith(".minecraft")), String.valueOf(launcher.gameDirectories()));
        assertTrue(launcher.note().contains("不解析"), launcher.note());
    }

    @Test
    void missingInstanceDirectoryIsNotTreatedAsGameDirectory(@TempDir Path root) throws Exception {
        Path hmclRoot = root.resolve(".hmcl");
        // 实例目录存在，但里面没有 .minecraft / minecraft —— 不能瞎猜
        mkdirs(hmclRoot.resolve("instances").resolve("Broken"));

        ExternalLauncherDetector.Launcher launcher =
                ExternalLauncherDetector.inspect("hmcl", hmclRoot);

        assertEquals(1, launcher.instanceCount(), "实例目录要数，但…");
        assertTrue(launcher.gameDirectories().isEmpty(), "…没有 .minecraft 就不该被当成游戏目录");
    }

    @Test
    void prismStyleInstanceUsesMinecraftSubdirectory(@TempDir Path root) throws Exception {
        Path prismRoot = root.resolve("PrismLauncher");
        mkdirs(prismRoot.resolve("instances").resolve("1.20.1").resolve("minecraft"));

        ExternalLauncherDetector.Launcher launcher =
                ExternalLauncherDetector.inspect("prism", prismRoot);

        assertEquals(1, launcher.gameDirectories().size());
        assertTrue(launcher.gameDirectories().get(0).endsWith("minecraft"));
        assertFalse(launcher.note().isBlank());
    }

    @Test
    void absentRootIsReportedAsNotExisting(@TempDir Path root) {
        ExternalLauncherDetector.Launcher launcher =
                ExternalLauncherDetector.inspect("hmcl", root.resolve("nope"));
        assertFalse(launcher.exists());
        assertTrue(launcher.gameDirectories().isEmpty());
        assertEquals(0, launcher.instanceCount());
    }

    @Test
    void adjacentDotMinecraftCountsOnlyWhenItHasVersions(@TempDir Path root) throws Exception {
        Path hmclRoot = root.resolve(".hmcl");
        mkdirs(hmclRoot.resolve(".minecraft").resolve("versions").resolve("1.7.10"));

        ExternalLauncherDetector.Launcher launcher =
                ExternalLauncherDetector.inspect("hmcl", hmclRoot);
        assertTrue(launcher.gameDirectories().stream().anyMatch(path -> path.endsWith(".minecraft")),
                String.valueOf(launcher.gameDirectories()));

        // 只有空 .minecraft、没有 versions/ 的不算
        Path other = root.resolve(".hmcl2");
        mkdirs(other.resolve(".minecraft"));
        assertTrue(ExternalLauncherDetector.inspect("hmcl", other).gameDirectories().isEmpty());
    }

    @Test
    void rootsAreStableAndAbsolute() {
        // 候选根不能为空且必须是绝对路径（否则界面展示与加入清单都会出错）
        assertFalse(ExternalLauncherDetector.hmclRoots().isEmpty());
        assertTrue(ExternalLauncherDetector.hmclRoots().stream().allMatch(Path::isAbsolute));
        assertFalse(ExternalLauncherDetector.prismRoots().isEmpty());
        assertTrue(ExternalLauncherDetector.prismRoots().stream().allMatch(Path::isAbsolute));
    }
}
