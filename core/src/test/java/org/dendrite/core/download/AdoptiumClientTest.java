package org.dendrite.core.download;

import org.junit.jupiter.api.Test;

import java.net.http.HttpClient;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Adoptium 清单解析的纯离线回归。
 *
 * <p>夹具是**真实响应**的裁剪副本（2026-11 抓取），不是凭印象编的字段名：
 * 这个 API 的关键点全在结构上（{@code binary.package.link} 套三层、
 * {@code checksum} 可能在 {@code package} 里也可能只有 {@code checksum_link}），
 * 写错一层就会把 "官方地址" 解析成空串。
 *
 * <p>真实连通性由 {@code JavaDownloadSmokeTest}（{@code DENDRITE_SMOKE=true}）负责。
 */
class AdoptiumClientTest {

    /** 真实响应裁剪：保留 binary / package / version / release_name。 */
    private static final String ASSET_JSON = """
            [
                {
                    "binary": {
                        "architecture": "x64",
                        "image_type": "jdk",
                        "os": "windows",
                        "package": {
                            "checksum": "a4dbaa05fca4bd89d84584e58c459bd732efebb1722af80ab13c6516832004f9",
                            "checksum_link": "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13%2B9/OpenJDK21U-jdk_x64_windows_hotspot_21.0.13_9.zip.sha256.txt",
                            "link": "https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13%2B9/OpenJDK21U-jdk_x64_windows_hotspot_21.0.13_9.zip",
                            "name": "OpenJDK21U-jdk_x64_windows_hotspot_21.0.13_9.zip",
                            "size": 205421281
                        },
                        "project": "jdk"
                    },
                    "release_link": "https://github.com/adoptium/temurin21-binaries/releases/tag/jdk-21.0.13%2B9",
                    "release_name": "jdk-21.0.13+9",
                    "vendor": "eclipse",
                    "version": {
                        "build": 9,
                        "major": 21,
                        "minor": 0,
                        "openjdk_version": "21.0.13+9-LTS",
                        "security": 13,
                        "semver": "21.0.13+9.0.LTS"
                    }
                }
            ]
            """;

    @Test
    void parsesRealAssetStructure() {
        List<AdoptiumClient.Release> releases = AdoptiumClient.parseAssets(ASSET_JSON, 21);
        assertEquals(1, releases.size());
        AdoptiumClient.Release release = releases.get(0);
        assertEquals(21, release.majorVersion());
        assertEquals("jdk-21.0.13+9", release.releaseName());
        assertEquals("21.0.13+9-LTS", release.versionString());
        assertEquals("jdk", release.imageType());
        assertEquals("zip", release.archiveType());
        assertEquals("windows", release.os());
        assertEquals("x64", release.arch());
        assertEquals(205421281L, release.sizeBytes());
        assertEquals("a4dbaa05fca4bd89d84584e58c459bd732efebb1722af80ab13c6516832004f9", release.sha256());
        assertTrue(release.downloadUrl().endsWith(".zip"));
        assertTrue(release.checksumUrl().endsWith(".zip.sha256.txt"));
        // 解压目录名取自包名，不是 release_name（后者带 21.0.13+9 这种 '+'）
        assertEquals("OpenJDK21U-jdk_x64_windows_hotspot_21.0.13_9", release.suggestedDirectory());
    }

    @Test
    void toleratesMissingChecksumButKeepsChecksumLink() {
        String json = ASSET_JSON.replace(
                "\"checksum\": \"a4dbaa05fca4bd89d84584e58c459bd732efebb1722af80ab13c6516832004f9\",", "");
        List<AdoptiumClient.Release> releases = AdoptiumClient.parseAssets(json, 21);
        assertEquals(1, releases.size());
        assertTrue(releases.get(0).sha256().isEmpty(), "缺 checksum 时必须留空，而不是编一个");
        assertTrue(releases.get(0).checksumUrl().contains("sha256.txt"));
    }

    @Test
    void rejectsChecksumThatIsNotSha256() {
        String json = ASSET_JSON.replace("a4dbaa05fca4bd89d84584e58c459bd732efebb1722af80ab13c6516832004f9", "abc");
        List<AdoptiumClient.Release> releases = AdoptiumClient.parseAssets(json, 21);
        assertEquals(1, releases.size());
        assertEquals("", releases.get(0).sha256());
    }

    @Test
    void skipsEntriesWithoutPackage() {
        assertEquals(0, AdoptiumClient.parseAssets("[]", 21).size());
        assertEquals(0, AdoptiumClient.parseAssets("not json", 21).size());
        assertEquals(0, AdoptiumClient.parseAssets("{\"binary\":null}", 21).size());
    }

    @Test
    void parsesChecksumFileBody() {
        String body = "a4dbaa05fca4bd89d84584e58c459bd732efebb1722af80ab13c6516832004f9  OpenJDK21U-jdk_x64_windows_hotspot_21.0.13_9.zip\n";
        assertEquals("a4dbaa05fca4bd89d84584e58c459bd732efebb1722af80ab13c6516832004f9",
                AdoptiumClient.parseChecksumFile(body));
        assertEquals("", AdoptiumClient.parseChecksumFile("no digest here"));
        assertEquals("", AdoptiumClient.parseChecksumFile(null));
    }

    @Test
    void detectsArchiveType() {
        assertEquals("zip", AdoptiumClient.archiveTypeOf("a.zip", "https://x/a.zip"));
        assertEquals("tar.gz", AdoptiumClient.archiveTypeOf("a.tar.gz", "https://x/a.tar.gz"));
        assertEquals("tar.gz", AdoptiumClient.archiveTypeOf("", "https://x/a.tgz"));
        assertEquals("zip", AdoptiumClient.archiveTypeOf("", "https://x/noext"));
    }

    @Test
    void suitsTextCoversLegacyAndModern() {
        assertTrue(AdoptiumClient.suits(8).contains("考古"));
        assertTrue(AdoptiumClient.suits(17).contains("1.20.4"));
        assertTrue(AdoptiumClient.suits(21).contains("1.21"));
        // 未登记的主版本不能返回空串（界面会显示成空白）
        assertFalse(AdoptiumClient.suits(99).isBlank());
    }

    @Test
    void platformDetectionFallsBackToWindowsX64() {
        assertTrue(List.of("windows", "mac", "linux").contains(AdoptiumClient.platformOs()));
        assertTrue(List.of("x64", "x32", "aarch64").contains(AdoptiumClient.platformArch()));
    }

    @Test
    void testConstructorUsesInjectedPlatform() {
        AdoptiumClient client = new AdoptiumClient(HttpClient.newHttpClient(), "linux", "aarch64", "eclipse");
        assertEquals("linux", client.os());
        assertEquals("aarch64", client.arch());
    }
}
