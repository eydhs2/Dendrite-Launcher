package org.dendrite.core.java;

import com.sun.net.httpserver.HttpServer;
import org.dendrite.core.download.AdoptiumClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Java 运行时安装器的端到端回归（下载 → SHA256 → 解压 → 挪位 → 自检）。
 *
 * <p>本地起一个 HTTP 服务器喂一个真的 zip 包，所以这条链路是真跑过的；
 * 只有最后那次 {@code java -version} 用假实现（{@link JavaRuntimeInstaller.Prober}），
 * 否则单测就得下一个 200 MB 的 JDK——那是冒烟的活，不是单测的。
 */
class JavaRuntimeInstallerTest {

    @TempDir
    Path tempRoot;

    private HttpServer server;
    private volatile byte[] servedBody;
    private Path jreRoot;

    @BeforeEach
    void setUp() throws IOException {
        servedBody = buildZip("jdk-test-21", "21");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/pkg.zip", exchange -> {
            byte[] body = servedBody;
            exchange.getResponseHeaders().add("Content-Type", "application/zip");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
        jreRoot = tempRoot.resolve("config").resolve("jre");
        Files.createDirectories(jreRoot);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    // ------------------------------------------------------------------

    @Test
    void installsVerifiedArchiveAndFlattensTopDirectory() throws Exception {
        JavaRuntimeInstaller installer = new JavaRuntimeInstaller(jreRoot, fakeProber());
        AdoptiumClient.Release release = releaseFor("jdk-test-21");
        List<JavaRuntimeInstaller.Step> steps = new ArrayList<>();

        JavaRuntimeInstaller.Installed installed = installer.install(
                release, sha256(servedBody), steps::add, () -> false);

        Path expectedHome = jreRoot.resolve("jdk-test-21");
        assertEquals(expectedHome.toAbsolutePath().normalize(), installed.home().toAbsolutePath().normalize());
        assertTrue(Files.isRegularFile(expectedHome.resolve("bin").resolve("java.exe")),
                "解压后必须把顶层目录拍平，bin/java 直接落在安装根下");
        assertTrue(Files.isRegularFile(expectedHome.resolve("release")));

        // 缓存里的安装包要清掉，不然每装一次就多留一个 200MB 的死文件
        try (var stream = Files.list(jreRoot.resolve(".cache"))) {
            assertEquals(0, stream.toList().size(), "下载缓存必须清理");
        }
        assertFalse(Files.exists(jreRoot.resolve(".tmp")), "临时解压目录必须清理");

        List<JavaRuntimeInstaller.Stage> stages = steps.stream().map(JavaRuntimeInstaller.Step::stage).toList();
        assertTrue(stages.contains(JavaRuntimeInstaller.Stage.DOWNLOADING));
        assertTrue(stages.contains(JavaRuntimeInstaller.Stage.VERIFYING));
        assertTrue(stages.contains(JavaRuntimeInstaller.Stage.EXTRACTING));
        assertEquals(JavaRuntimeInstaller.Stage.COMPLETED, stages.get(stages.size() - 1));
        assertEquals("21.0.13", installed.versionString());
    }

    @Test
    void rejectsInstallWithoutOfficialChecksum() {
        JavaRuntimeInstaller installer = new JavaRuntimeInstaller(jreRoot, fakeProber());
        AdoptiumClient.Release release = releaseFor("jdk-no-checksum");
        IOException error = assertThrows(IOException.class,
                () -> installer.install(release, "", step -> { }, () -> false));
        assertTrue(error.getMessage().contains("SHA256"), error.getMessage());
    }

    @Test
    void rejectsArchiveWhoseDigestDoesNotMatch() {
        JavaRuntimeInstaller installer = new JavaRuntimeInstaller(jreRoot, fakeProber());
        AdoptiumClient.Release release = releaseFor("jdk-bad-digest");
        String wrong = "0".repeat(64);
        IOException error = assertThrows(IOException.class,
                () -> installer.install(release, wrong, step -> { }, () -> false));
        assertTrue(error.getMessage().contains("SHA256"), error.getMessage());
        // 校验失败必须删掉下载的包，不能留下一个"看起来装过"的缓存
        assertFalse(Files.exists(jreRoot.resolve("jdk-bad-digest")));
    }

    @Test
    void stoppingCancellationAbortsInstall() {
        JavaRuntimeInstaller installer = new JavaRuntimeInstaller(jreRoot, fakeProber());
        AdoptiumClient.Release release = releaseFor("jdk-cancelled");
        AtomicBoolean cancelled = new AtomicBoolean(true);
        assertThrows(JavaRuntimeInstaller.CancelledException.class,
                () -> installer.install(release, sha256(servedBody), step -> { }, cancelled::get));
        assertFalse(Files.exists(jreRoot.resolve("jdk-cancelled")));
    }

    @Test
    void reusesExistingRuntimeInsteadOfFailing() throws Exception {
        JavaRuntimeInstaller installer = new JavaRuntimeInstaller(jreRoot, fakeProber());
        AdoptiumClient.Release release = releaseFor("jdk-test-21");
        installer.install(release, sha256(servedBody), step -> { }, () -> false);
        // 第二次装同一版本：直接复用，不报错、不重复搬目录
        JavaRuntimeInstaller.Installed second =
                installer.install(release, sha256(servedBody), step -> { }, () -> false);
        assertTrue(Files.isRegularFile(second.executable()));
    }

    @Test
    void extractionRejectsPathTraversalEntry() throws Exception {
        Path evil = tempRoot.resolve("evil.zip");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(evil))) {
            zip.putNextEntry(new ZipEntry("../../escaped.txt"));
            zip.write("pwned".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        Path destination = tempRoot.resolve("extract-here");
        IOException error = assertThrows(IOException.class,
                () -> JavaRuntimeInstaller.extractZip(evil, destination));
        assertTrue(error.getMessage().contains("非法路径"), error.getMessage());
        assertFalse(Files.exists(tempRoot.resolve("escaped.txt")));
    }

    @Test
    void removeOnlyTouchesLauncherManagedDirectories() throws Exception {
        JavaRuntimeInstaller installer = new JavaRuntimeInstaller(jreRoot, fakeProber());
        Path managed = jreRoot.resolve("jdk-managed");
        Files.createDirectories(managed.resolve("bin"));
        Files.writeString(managed.resolve("bin").resolve("java.exe"), "stub");

        // 系统路径必须拒绝
        Path systemJava = tempRoot.resolve("outside").resolve("jdk-system");
        Files.createDirectories(systemJava.resolve("bin"));
        assertFalse(installer.remove(systemJava), "配置目录之外的 Java 一律不允许删");
        assertTrue(Files.isDirectory(systemJava));
        // jre 根本身不允许删
        assertFalse(installer.remove(jreRoot));

        assertTrue(installer.remove(managed));
        assertFalse(Files.exists(managed));
    }

    @Test
    void sha256MatchesKnownDigest() throws Exception {
        Path file = tempRoot.resolve("abc.txt");
        Files.writeString(file, "abc");
        // 标准摘要：SHA256("abc")
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                JavaRuntimeInstaller.sha256Of(file));
    }

    @Test
    void locateExecutableFindsPlatformBinary() throws Exception {
        Path home = tempRoot.resolve("home");
        Files.createDirectories(home.resolve("bin"));
        assertTrue(JavaRuntimeInstaller.locateExecutable(home) == null);
        Files.writeString(home.resolve("bin").resolve("java.exe"), "stub");
        assertNotNull(JavaRuntimeInstaller.locateExecutable(home));
    }

    // ------------------------------------------------------------------

    private JavaRuntimeInstaller.Prober fakeProber() {
        return (home, release) -> {
            Path executable = JavaRuntimeInstaller.locateExecutable(home);
            if (executable == null) {
                throw new IOException("测试包缺少 bin/java");
            }
            return new JavaRuntimeInstaller.Installed(home, executable, "21.0.13");
        };
    }

    private AdoptiumClient.Release releaseFor(String directoryName) {
        return new AdoptiumClient.Release(
                21, "jdk-21.0.13+9", "21.0.13+9-LTS", "jdk", "zip", "windows", "x64",
                "http://127.0.0.1:" + server.getAddress().getPort() + "/pkg.zip",
                servedBody.length, sha256(servedBody), "", directoryName + ".zip");
    }

    /** 造一个与官方包同构的 zip：一层顶层目录 + bin/java。 */
    private static byte[] buildZip(String topDirectory, String version) throws IOException {
        java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(buffer)) {
            zip.putNextEntry(new ZipEntry(topDirectory + "/"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(topDirectory + "/release"));
            zip.write(("JAVA_VERSION=\"" + version + "\"\n").getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(topDirectory + "/bin/"));
            zip.closeEntry();
            zip.putNextEntry(new ZipEntry(topDirectory + "/bin/java.exe"));
            zip.write("stub".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        return buffer.toByteArray();
    }

    private static String sha256(byte[] bytes) {
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(digest.digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
