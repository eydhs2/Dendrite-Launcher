package org.dendrite.core.install;

import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * installer 重试判定的离线回归。
 *
 * <p>背景：NeoForge / Forge 官方 installer 的下载器**没有重试**，任一库读超时就整体退出 1，
 * 报 `These libraries failed to download. Try again.`。已下载的库会留在本地，
 * 所以网络类失败重跑一次几乎必然成功；而"确定性错误"（缺 Java、原版没装）重跑只是浪费三倍时间。
 *
 * <p>这条测试守的就是这两类必须被区分开。
 */
class ForgeInstallerRetryTest {

    private static IOException failure(String message) {
        return new IOException(message);
    }

    @Test
    void networkFlakesAreRetryable() {
        assertTrue(ForgeInstaller.isRetryableInstallerFailure(failure(
                "NeoForge 安装器退出码 1：These libraries failed to download. Try again.")));
        assertTrue(ForgeInstaller.isRetryableInstallerFailure(failure(
                "安装器超时（1200 秒）")));
        assertTrue(ForgeInstaller.isRetryableInstallerFailure(failure(
                "java.net.SocketTimeoutException: Read timed out")));
        assertTrue(ForgeInstaller.isRetryableInstallerFailure(failure(
                "java.net.SocketException: Connection reset")));
        assertTrue(ForgeInstaller.isRetryableInstallerFailure(failure(
                "Failed to download from https://maven.neoforged.net/...")));
    }

    @Test
    void deterministicFailuresAreNotRetried() {
        assertFalse(ForgeInstaller.isRetryableInstallerFailure(failure(
                "原版 1.21.1 尚未安装，无法安装 NeoForge。请先安装原版游戏。")));
        assertFalse(ForgeInstaller.isRetryableInstallerFailure(failure(
                "没有找到 Java 21 或更高版本，请先安装并在设置中指定 Java 路径")));
        assertFalse(ForgeInstaller.isRetryableInstallerFailure(failure(
                "所有候选源均无法提供有效 installer SHA1：https://maven.neoforged.net/...")));
        assertFalse(ForgeInstaller.isRetryableInstallerFailure(null));
        assertFalse(ForgeInstaller.isRetryableInstallerFailure(failure("")));
    }
}
