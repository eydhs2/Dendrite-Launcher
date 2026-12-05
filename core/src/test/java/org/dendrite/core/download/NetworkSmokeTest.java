package org.dendrite.core.download;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实网络冒烟测试：从 BMCLAPI 下载一个真实的 Minecraft 客户端 jar，并校验官方 SHA1。
 *
 * <p>默认**不执行**（避免 CI 依赖外网）。手动运行：
 * <pre>
 * PowerShell:  $env:DENDRITE_SMOKE="true"; ./gradlew.bat :core:test --tests "*NetworkSmokeTest*"
 * Bash:        DENDRITE_SMOKE=true ./gradlew :core:test --tests "*NetworkSmokeTest*"
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
class NetworkSmokeTest {

    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(20))
            .build();

    private String get(URI uri) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("User-Agent", "DendriteLauncher/0.1")
                .timeout(Duration.ofSeconds(60))
                .GET()
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), "请求失败：" + uri);
        return response.body();
    }

    @Test
    void downloadsRealClientJarFromBmclApi() throws Exception {
        MirrorRules rules = MirrorRules.bmclApi();

        // 1) 版本清单（BMCLAPI 镜像）
        String manifestUrl = rules.resolveFirst(
                "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json",
                MirrorRules.Mode.PREFER_MIRROR);
        System.out.println("[1] 版本清单: " + manifestUrl);

        JsonObject manifest = JsonParser.parseString(get(URI.create(manifestUrl))).getAsJsonObject();
        String latest = manifest.getAsJsonObject("latest").get("release").getAsString();
        System.out.println("[2] 最新正式版: " + latest);

        String versionMetaUrl = null;
        for (JsonElement element : manifest.getAsJsonArray("versions")) {
            JsonObject version = element.getAsJsonObject();
            if (latest.equals(version.get("id").getAsString())) {
                versionMetaUrl = version.get("url").getAsString();
                break;
            }
        }
        assertNotNull(versionMetaUrl, "清单中应能找到 " + latest);

        String resolvedMetaUrl = rules.resolveFirst(versionMetaUrl, MirrorRules.Mode.PREFER_MIRROR);
        System.out.println("[3] 版本元数据: " + resolvedMetaUrl);

        // 2) 版本 JSON → client.jar 的 url / sha1 / size
        JsonObject versionJson = JsonParser.parseString(get(URI.create(resolvedMetaUrl))).getAsJsonObject();
        JsonObject client = versionJson.getAsJsonObject("downloads").getAsJsonObject("client");
        String sha1 = client.get("sha1").getAsString();
        long size = client.get("size").getAsLong();
        String clientUrl = client.get("url").getAsString();
        System.out.printf("[4] client.jar size=%.2f MiB sha1=%s%n", size / 1024.0 / 1024.0, sha1);

        // 3) 用我们的下载器拉取（走镜像 + 多线程 + SHA1 校验）
        List<String> candidates = rules.resolve(clientUrl, MirrorRules.Mode.PREFER_MIRROR);
        System.out.println("[5] 候选源: " + candidates);

        Path workDir = Files.createTempDirectory("dendrite-smoke");
        Path destination = workDir.resolve("client-" + latest + ".jar");
        DownloadSpec spec = new DownloadSpec("client.jar", candidates, destination, sha1, size);

        AtomicLong maxSpeed = new AtomicLong();
        try (ResumableDownloader downloader = new ResumableDownloader(8, 3)) {
            DownloadResult result = downloader.download(spec, progress -> {
                maxSpeed.accumulateAndGet(progress.bytesPerSecond(), Math::max);
                if (progress.bytesDownloaded() % (8L * 1024 * 1024) < 512 * 1024) {
                    System.out.printf("    进度 %.1f%%  %.2f MiB/s  剩余 %ds%n",
                            progress.ratio() * 100, progress.bytesPerSecond() / 1024.0 / 1024.0,
                            progress.etaSeconds());
                }
            });

            System.out.println("[6] 完成: " + result);
            System.out.printf("[7] 峰值速度 %.2f MiB/s, 分块数 %d, 耗时 %d ms%n",
                    maxSpeed.get() / 1024.0 / 1024.0, result.chunkCount(), result.elapsedMs());

            assertEquals(sha1, result.sha1(), "SHA1 必须与 Mojang 官方值一致");
            assertEquals(size, result.bytes(), "字节数必须与官方一致");
            assertEquals(size, Files.size(destination));
            assertTrue(result.chunkCount() > 1, "应启用多线程分块下载");
        }

        // 4) 再跑一次应命中缓存（0 网络开销）
        try (ResumableDownloader downloader = new ResumableDownloader(8, 3)) {
            DownloadResult cached = downloader.download(spec, DownloadListener.NOOP);
            assertTrue(cached.fromCache(), "第二次下载应直接命中本地缓存");
            System.out.println("[8] 缓存命中验证通过");
        }

        System.out.println("[9] 冒烟测试全部通过 ✔");
    }
}
