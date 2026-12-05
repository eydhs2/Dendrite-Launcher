package org.dendrite.core.install;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.core.download.DownloadSpec;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.NetworkPolicy;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.InstallProgress;
import org.dendrite.proto.v1.LoaderVersion;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实网络冒烟：**六个加载器的"能不能装"结论都是跑出来的，不是猜的**。
 *
 * <p>每个用例都把实测结果打到 stdout（URL、HTTP 状态、资产名、签名、版本目录），
 * 出问题时能直接从报告里对账；默认不执行，手动运行：
 *
 * <pre>
 * $env:DENDRITE_SMOKE="true"
 * # 需要代理时再带 $env:DENDRITE_HTTP_PROXY="http://127.0.0.1:7897"
 * ./gradlew.bat :core:test --tests "*LoaderInstallSmokeTest*" --info
 * </pre>
 *
 * <p>Morrow 那条用例是**反向断言**：它证明"当前发行物里没有 Windows 原生库"，
 * 所以 {@code implemented=false} 是有依据的。等上游哪天补了 windows natives，
 * 这条用例会失败——那时才是把 Morrow 改成可装的信号。
 */
@EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
class LoaderInstallSmokeTest {

    private final HttpClient http = NetworkPolicy.newClientBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(20))
            .build();

    // ------------------------------------------------------------------
    //  Legacy Fabric：完整走一遍"列版本 → 下库 → 写版本 JSON"
    // ------------------------------------------------------------------

    @Test
    void legacyFabricInstallsEndToEnd(@TempDir Path root) throws Exception {
        System.out.println("[LF] 出站代理：" + NetworkPolicy.describe());
        try (ResumableDownloader downloader = new ResumableDownloader(8, 3)) {
            GameDirectory game = GameDirectory.of(root);
            MetaLoaderInstaller installer = new MetaLoaderInstaller(
                    MirrorRules.bmclApi(), downloader, game);

            List<LoaderVersion> versions = installer.listLoaderVersions(
                    MetaLoaderInstaller.Flavor.LEGACY_FABRIC, "1.8.9", true,
                    MirrorRules.Mode.PREFER_OFFICIAL);
            System.out.println("[LF] 1.8.9 可用 loader 版本数：" + versions.size()
                    + "，前三个：" + versions.stream().limit(3)
                            .map(LoaderVersion::getVersion).toList());
            assertFalse(versions.isEmpty(), "meta.legacyfabric.net 应该给出 1.8.9 的 loader 版本");

            String loaderVersion = versions.get(0).getVersion();
            List<InstallProgress> progress = new ArrayList<>();
            MetaLoaderInstaller.InstallOutcome outcome = installer.install(
                    MetaLoaderInstaller.Flavor.LEGACY_FABRIC,
                    new MetaLoaderInstaller.InstallParams("1.8.9", loaderVersion,
                            MirrorRules.Mode.PREFER_OFFICIAL, 8),
                    progress::add, () -> false);

            System.out.println("[LF] 安装结果：versionId=" + outcome.versionId()
                    + " loader=" + outcome.loaderVersion()
                    + " libs=" + outcome.libraryCount()
                    + " bytes=" + outcome.downloadedBytes());
            assertEquals("legacyfabric-fabric-loader-" + loaderVersion + "-1.8.9",
                    outcome.versionId(), "版本目录名必须带 legacyfabric- 命名空间");

            Path json = game.versionJson(outcome.versionId());
            assertTrue(Files.isRegularFile(json), "版本 JSON 必须落盘：" + json);
            JsonObject parsed = JsonParser.parseString(Files.readString(json)).getAsJsonObject();
            assertEquals(outcome.versionId(), parsed.get("id").getAsString(),
                    "目录名与 json 的 id 必须一致");
            assertEquals("1.8.9", parsed.get("inheritsFrom").getAsString());
            assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient",
                    parsed.get("mainClass").getAsString());
            assertFalse(parsed.getAsJsonArray("libraries").isEmpty());
            assertFalse(progress.isEmpty(), "安装过程必须有进度回调");
            System.out.println("[LF] 版本 JSON：" + json + "（" + parsed.getAsJsonArray("libraries").size()
                    + " 个库）");
        }
    }

    // ------------------------------------------------------------------
    //  Cleanroom / Forbric：真实 API 清单 + 真实 sha256 校验
    // ------------------------------------------------------------------

    @Test
    void cleanroomInstallerIsListedAndMatchesItsGithubDigest(@TempDir Path root) throws Exception {
        verifyReleaseAsset(GitHubReleaseInstaller.Flavor.CLEANROOM, "1.12.2", root);
    }

    @Test
    void forbricInstallerIsListedAndMatchesItsGithubDigest(@TempDir Path root) throws Exception {
        verifyReleaseAsset(GitHubReleaseInstaller.Flavor.FORBRIC, "26.2", root);
    }

    private void verifyReleaseAsset(GitHubReleaseInstaller.Flavor flavor, String minecraftVersion,
                                    Path root) throws Exception {
        String tag = "[" + flavor.displayName() + "]";
        try (ResumableDownloader downloader = new ResumableDownloader(4, 3)) {
            GitHubReleaseInstaller installer = new GitHubReleaseInstaller(
                    MirrorRules.bmclApi(), downloader, GameDirectory.of(root));

            List<GitHubReleaseInstaller.Release> releases =
                    installer.releases(flavor, minecraftVersion);
            System.out.println(tag + " " + flavor.repo() + " 可安装发行版：" + releases.stream()
                    .map(r -> r.version() + "/" + r.assetName()).toList());
            assertFalse(releases.isEmpty(), flavor.repo() + " 应该有 installer 资产");

            GitHubReleaseInstaller.Release newest = releases.get(0);
            System.out.println(tag + " 选中 " + newest.version() + "：" + newest.assetName()
                    + " sha256=" + newest.sha256());
            assertEquals(64, newest.sha256().length(),
                    "GitHub API 必须给出 sha256 digest，否则不能自动安装");

            Path target = root.resolve("installer.jar");
            downloader.download(new DownloadSpec(newest.assetName(),
                    List.of(newest.assetUrl()), target, null, -1), progress -> { });
            String actual = FileDigest.sha256(target);
            System.out.println(tag + " 下载 " + Files.size(target) + " 字节，实测 sha256=" + actual
                    + "（期望 " + newest.sha256() + "）");
            assertEquals(newest.sha256(), actual, "下载字节必须与 GitHub 的 digest 一致");

            // 顺带核对 installer 的入口点，免得哪天换成别的资产还自以为能装
            String mainClass = mainClassOf(target);
            System.out.println(tag + " installer Main-Class=" + mainClass);
            assertEquals("CLEANROOM".equals(flavor.name())
                            ? "com.cleanroommc.installer.Main"
                            : "net.forbric.installer.kernel.Main",
                    mainClass, "installer 入口类变了，说明安装方式需要重新核实");
        }
    }

    // ------------------------------------------------------------------
    //  LiteLoader：清单 md5 与镜像字节是否仍然一致
    // ------------------------------------------------------------------

    @Test
    void liteloaderJarStillMatchesManifestMd5(@TempDir Path root) throws Exception {
        // 官方清单里 1.10.2 有 RELEASE 构建（不是只有 SNAPSHOT），是最稳的核对点
        try (ResumableDownloader downloader = new ResumableDownloader(4, 3)) {
            GameDirectory game = GameDirectory.of(root);
            LiteLoaderInstaller installer = new LiteLoaderInstaller(game);

            List<LiteLoaderInstaller.Option> options = installer.listOptions("1.10.2");
            assertFalse(options.isEmpty(), "官方 versions.json 应该仍能给出 1.10.2");
            LiteLoaderInstaller.Option option = options.get(0);
            System.out.println("[LiteLoader] 清单：version=" + option.version()
                    + " file=" + option.fileName() + " md5=" + option.md5()
                    + " tweakClass=" + option.tweakClass());

            // 造一个"原版已安装"的最小前置，让 install() 走真正的候选+校验流程
            Path vanilla = game.versionDir("1.10.2").resolve("1.10.2.json");
            Files.createDirectories(vanilla.getParent());
            Files.writeString(vanilla, "{\"id\":\"1.10.2\",\"type\":\"release\"}");

            List<String> logs = new ArrayList<>();
            LiteLoaderInstaller.Outcome outcome = installer.install("1.10.2", option, logs::add);
            String actualMd5 = LiteLoaderInstaller.md5(outcome.jar());
            System.out.println("[LiteLoader] 已接受来源 = " + logs.stream()
                    .filter(line -> line.startsWith("来源：")).findFirst().orElse("(未记录)")
                    + "，jar=" + outcome.jar() + " 实测 md5=" + actualMd5);
            assertEquals(option.md5(), actualMd5, "落盘的 jar 必须与官方清单 md5 一致");
            assertTrue(Files.isRegularFile(outcome.versionJson()), "版本 JSON 必须写出来");
            System.out.println("[LiteLoader] 版本 JSON=" + outcome.versionJson());
        }
    }

    // ------------------------------------------------------------------
    //  Morrow：反向断言——发行物里没有 Windows 原生库，所以不能自动安装
    // ------------------------------------------------------------------

    @Test
    void morrowClientJarStillShipsNoWindowsNative(@TempDir Path root) throws Exception {
        String json = fetch("https://api.github.com/repos/" + GitHubReleaseCatalog.MORROW_REPO
                + "/releases?per_page=1");
        JsonObject release = JsonParser.parseString(json).getAsJsonArray().get(0).getAsJsonObject();
        String assetName = "";
        String assetUrl = "";
        String digest = "";
        for (JsonElement element : release.getAsJsonArray("assets")) {
            JsonObject asset = element.getAsJsonObject();
            String name = asset.get("name").getAsString();
            if (name.startsWith("morrow-client-") && name.endsWith(".jar")) {
                assetName = name;
                assetUrl = asset.get("browser_download_url").getAsString();
                digest = FileDigest.parseGithubSha256(
                        asset.has("digest") ? asset.get("digest").getAsString() : "");
                break;
            }
        }
        assertFalse(assetName.isEmpty(), "Morrow 应该有 morrow-client-*.jar 资产");
        assertFalse(digest.isEmpty(), "GitHub 应该给 client jar 一个 sha256 digest");

        Path jar = root.resolve("morrow-client.jar");
        try (ResumableDownloader downloader = new ResumableDownloader(4, 3)) {
            downloader.download(new DownloadSpec(assetName, List.of(assetUrl), jar, null, -1),
                    progress -> { });
        }
        assertEquals(digest, FileDigest.sha256(jar), "下载字节必须与 GitHub digest 一致");

        List<String> natives = new ArrayList<>();
        String premain = "";
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.getName().startsWith("natives/") && !entry.isDirectory()) {
                    natives.add(entry.getName());
                }
                if (entry.getName().equals("META-INF/MANIFEST.MF")) {
                    String manifest = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                    for (String line : manifest.split("\r?\n")) {
                        if (line.toLowerCase(Locale.ROOT).startsWith("premain-class:")) {
                            premain = line.substring(line.indexOf(':') + 1).trim();
                        }
                    }
                }
            }
        }
        System.out.println("[Morrow] " + assetName + " 打包的原生库：" + natives
                + "，Premain-Class=" + premain);
        assertTrue(premain.contains("MorrowAgent"),
                "Morrow 的 client jar 是 Java Agent（靠 premain 注入），没有 installer:" + premain);
        assertTrue(natives.stream().noneMatch(name -> name.contains("windows")),
                "如果这里失败，说明上游补了 Windows 原生库 —— Morrow 可以考虑改成可装了：" + natives);

        // 结论与目录声明必须一致
        assertNull(GitHubReleaseInstaller.Flavor.of(
                org.dendrite.proto.v1.LoaderKind.LOADER_KIND_MORROW));
        assertFalse(LoaderCatalog.byId("morrow").implemented());
    }

    // ------------------------------------------------------------------

    private String fetch(String url) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "DendriteLauncher/0.1")
                .header("Accept", "application/vnd.github+json")
                .timeout(Duration.ofSeconds(60))
                .GET()
                .build();
        HttpResponse<String> response = http.send(request,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode(), "请求失败（" + response.statusCode() + "）：" + url);
        assertNotNull(response.body());
        return response.body();
    }

    private static String mainClassOf(Path jar) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(jar))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.getName().equals("META-INF/MANIFEST.MF")) {
                    continue;
                }
                String manifest = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                for (String line : manifest.split("\r?\n")) {
                    if (line.toLowerCase(Locale.ROOT).startsWith("main-class:")) {
                        return line.substring(line.indexOf(':') + 1).trim();
                    }
                }
            }
        }
        return "";
    }
}
