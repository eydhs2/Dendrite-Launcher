package org.dendrite.core.java;

import org.dendrite.core.download.AdoptiumClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Java 一键安装的**联网**专项（{@code DENDRITE_SMOKE=true}）。
 *
 * <p>两级验证：
 * <ol>
 *   <li>只要 {@code DENDRITE_SMOKE=true}：问真实 Adoptium API，确认清单结构、官方 SHA256、
 *       平台筛选都对得上（不下载 200 MB）；</li>
 *   <li>再加 {@code DENDRITE_SMOKE_JAVA_DOWNLOAD=true}：**真的下一个 JDK 并装到临时目录**，
 *       然后用它自己的 {@code java -version} 验活。</li>
 * </ol>
 *
 * <p>为什么要第二级：解压成功不等于能用（缺 DLL、被杀软删文件、包结构变了都见过），
 * 而且"官方 SHA256 校验通过"这件事只能拿真包才验得出来。
 */
class JavaDownloadSmokeTest {

    private static boolean networkEnabled() {
        return "true".equalsIgnoreCase(System.getenv("DENDRITE_SMOKE"));
    }

    private static boolean downloadEnabled() {
        return networkEnabled() && "true".equalsIgnoreCase(System.getenv("DENDRITE_SMOKE_JAVA_DOWNLOAD"));
    }

    @Test
    void listsRealAdoptiumCatalogWithOfficialChecksums() throws Exception {
        assumeTrue(networkEnabled(), "未开启 DENDRITE_SMOKE，跳过联网用例");

        AdoptiumClient client = new AdoptiumClient();
        AdoptiumClient.Catalog catalog = client.latestFor(AdoptiumClient.DEFAULT_MAJORS, true);

        System.out.println("[smoke] Java 清单：" + catalog.releases().size() + " 条，耗时 "
                + catalog.elapsedMs() + " ms，notices=" + catalog.notices());
        for (AdoptiumClient.Release release : catalog.releases()) {
            System.out.printf(Locale.ROOT, "[smoke]   Java %-2d %-22s %-24s %6.1f MiB sha256=%s%n",
                    release.majorVersion(), release.releaseName(), release.downloadUrl(),
                    release.sizeBytes() / 1024.0 / 1024.0,
                    release.sha256().isEmpty() ? "(需另取)" : release.sha256().substring(0, 12) + "…");
        }

        assertFalse(catalog.releases().isEmpty(), "真实 API 必须至少返回一条发布");
        for (AdoptiumClient.Release release : catalog.releases()) {
            assertTrue(release.downloadUrl().startsWith("https://"), "下载地址必须是 https：" + release.downloadUrl());
            assertTrue(release.os().equals(client.os()), "平台必须与请求一致：" + release.os());
            assertTrue(release.arch().equals(client.arch()), "架构必须与请求一致：" + release.arch());
            assertTrue(release.sizeBytes() > 20L * 1024 * 1024, "JDK 包不可能小于 20 MiB");
            String sha = client.resolveSha256(release);
            assertTrue(sha.matches("[0-9a-f]{64}"), "必须能从官方来源取到 64 位 SHA256：" + sha);
        }
        // 缓存生效：第二次查询不应再打网络
        long startedAt = System.nanoTime();
        AdoptiumClient.Catalog cached = client.latestFor(AdoptiumClient.DEFAULT_MAJORS, false);
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
        assertEquals(catalog.releases().size(), cached.releases().size());
        assertTrue(elapsedMs < 500, "命中缓存却花了 " + elapsedMs + " ms");
    }

    @Test
    void downloadsAndInstallsRealRuntime(@TempDir Path tempRoot) throws Exception {
        assumeTrue(downloadEnabled(),
                "未开启 DENDRITE_SMOKE_JAVA_DOWNLOAD，跳过真实下载（约 200 MB）");

        int major = Integer.parseInt(System.getenv().getOrDefault("DENDRITE_SMOKE_JAVA_MAJOR", "17"));
        AdoptiumClient client = new AdoptiumClient();
        AdoptiumClient.Release release = client.latest(major, true).get(0);
        String sha256 = client.resolveSha256(release);
        System.out.printf(Locale.ROOT, "[smoke] 安装 Java %d：%s（%.1f MiB）%n",
                major, release.downloadUrl(), release.sizeBytes() / 1024.0 / 1024.0);

        Path jreRoot = tempRoot.resolve("jre");
        JavaRuntimeInstaller installer = new JavaRuntimeInstaller(jreRoot);
        List<String> stages = new ArrayList<>();
        long startedAt = System.nanoTime();

        JavaRuntimeInstaller.Installed installed = installer.install(
                release, sha256,
                step -> {
                    stages.add(step.stage().name());
                    if (step.stage() == JavaRuntimeInstaller.Stage.COMPLETED
                            || step.stage() == JavaRuntimeInstaller.Stage.VERIFYING) {
                        System.out.println("[smoke] " + step.stage() + " · " + step.message());
                    }
                },
                () -> false);

        long seconds = (System.nanoTime() - startedAt) / 1_000_000_000L;
        System.out.printf(Locale.ROOT, "[smoke] 安装完成：%s（%s），用时 %d s，阶段 %s%n",
                installed.versionString(), installed.executable(), seconds, stages);

        assertTrue(Files.isRegularFile(installed.executable()), "安装后必须存在 java 可执行文件");
        assertTrue(installed.home().startsWith(jreRoot), "必须装在自己管理的 jre 目录下");
        assertTrue(installed.versionString().startsWith(String.valueOf(major)),
                "自检版本号与请求的主版本不一致：" + installed.versionString());
        assertTrue(stages.contains("DOWNLOADING"));
        assertTrue(stages.contains("VERIFYING"));
        assertTrue(stages.contains("EXTRACTING"));
        assertTrue(stages.contains("PROBING"));
        assertEquals("COMPLETED", stages.get(stages.size() - 1));
        // 缓存与临时目录必须干净
        assertFalse(Files.exists(jreRoot.resolve(".tmp")));

        // 让探测真的把这个运行时找出来（验证"装完就能用"的闭环，而不只是文件存在）
        JavaDiscovery discovery = new JavaDiscovery(jreRoot);
        boolean found = discovery.scan(JavaDiscovery.ScanOptions.defaults()).stream()
                .anyMatch(info -> info.majorVersion() == major
                        && info.executable().toAbsolutePath().normalize()
                        .equals(installed.executable().toAbsolutePath().normalize()));
        assertTrue(found, "新装的运行时必须能被 JavaDiscovery 扫到");
    }
}
