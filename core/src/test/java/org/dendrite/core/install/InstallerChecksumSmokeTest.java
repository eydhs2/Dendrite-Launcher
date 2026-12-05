package org.dendrite.core.install;

import org.dendrite.core.download.DownloadResult;
import org.dendrite.core.download.DownloadSpec;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.NetworkPolicy;
import org.dendrite.core.download.ResumableDownloader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实网络冒烟：**installer 的可信校验和**与 installer 本体能否拿到并校验通过。
 *
 * <p>这条用例存在的唯一原因：M1 曾长期卡在"NeoForge 21.1.265 取不到有效期望 SHA1"
 * （官方 maven 连接超时、BMCLAPI 的 .sha1/.sha256 是 404）。没有独立期望哈希就不能安装，
 * 也不能用自己下载的字节自算哈希自证。所以这里把"旁文件必须给出 40 位十六进制"钉成回归。
 *
 * <p>默认不执行，手动运行：
 * <pre>
 * $env:DENDRITE_SMOKE="true"
 * $env:DENDRITE_HTTP_PROXY="http://127.0.0.1:7897"   # 需要代理时
 * ./gradlew.bat :core:test --tests "*InstallerChecksumSmokeTest*"
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
class InstallerChecksumSmokeTest {

    /** 本次验收锁定的 NeoForge 版本（官方 maven 里的 release 构建）。 */
    private static final String NEOFORGE_VERSION = System.getenv().getOrDefault(
            "DENDRITE_SMOKE_NEOFORGE_VERSION", "21.1.265");

    private final HttpClient http = NetworkPolicy.newClientBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(20))
            .build();

    private String fetchText(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "DendriteLauncher/0.1")
                .timeout(Duration.ofSeconds(60))
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(
                StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode(), "请求失败（" + response.statusCode() + "）：" + url);
        return response.body();
    }

    @Test
    void neoforgeInstallerHasTrustedChecksumAndDownloads() throws Exception {
        System.out.println("[0] 出站代理：" + NetworkPolicy.describe());

        String installerUrl = ForgeInstaller.installerUrl(
                ForgeInstaller.Flavor.NEOFORGE, "1.21.1", NEOFORGE_VERSION);
        System.out.println("[1] installer 地址：" + installerUrl);

        String checksumUrl = installerUrl + ".sha1";
        String raw = fetchText(checksumUrl);
        String expectedSha1 = ForgeInstaller.parseInstallerSha1(raw);
        System.out.println("[2] 可信期望 SHA1：" + expectedSha1 + "（来源 " + checksumUrl + "）");
        assertTrue(expectedSha1.matches("[0-9a-f]{40}"), "期望 SHA1 必须是 40 位小写十六进制");

        // 下载本体并按上面的期望哈希校验；校验不过会抛 DownloadException
        MirrorRules mirrors = MirrorRules.bmclApi();
        List<String> candidates = mirrors.resolve(installerUrl, MirrorRules.Mode.PREFER_OFFICIAL);
        System.out.println("[3] 下载候选：" + candidates);

        Path target = Files.createTempDirectory("dendrite-installer-smoke")
                .resolve("neoforge-" + NEOFORGE_VERSION + "-installer.jar");
        DownloadSpec spec = new DownloadSpec("neoforge-installer.jar", candidates, target,
                expectedSha1, -1);
        try (ResumableDownloader downloader = new ResumableDownloader(8, 3)) {
            DownloadResult result = downloader.download(spec, org.dendrite.core.download.DownloadListener.NOOP);
            System.out.printf("[4] 已下载 %.2f MiB，实际 SHA1 %s，来源 %s，耗时 %d ms%n",
                    result.bytes() / 1024.0 / 1024.0, result.sha1(),
                    result.fromCache() ? "本地缓存" : result.sourceUrl(), result.elapsedMs());
            assertEquals(expectedSha1, result.sha1(), "下载结果必须与可信期望 SHA1 一致");
            assertEquals(result.bytes(), Files.size(target));
        } finally {
            Files.deleteIfExists(target);
        }

        // Forge 侧保持同一契约（相对路径也要能给出旁文件），避免只修 NeoForge 忘了 Forge
        String forgeUrl = ForgeInstaller.installerUrl(
                ForgeInstaller.Flavor.FORGE, "1.20.1", "47.4.28");
        String forgeSha1 = ForgeInstaller.parseInstallerSha1(fetchText(forgeUrl + ".sha1"));
        System.out.println("[5] Forge 47.4.28 期望 SHA1：" + forgeSha1);
        assertEquals(40, forgeSha1.length());
        assertTrue(forgeSha1.equals(forgeSha1.toLowerCase(Locale.ROOT)));
    }
}
