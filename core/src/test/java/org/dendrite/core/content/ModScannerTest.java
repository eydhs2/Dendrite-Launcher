package org.dendrite.core.content;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 本地模组检查的离线回归。
 *
 * <p>用真实的 zip 文件（不是 mock）覆盖四类真实故障：缺前置、同模组多份、跨加载器、
 * 以及不可识别的 jar。这几类正是"游戏一启动就闪退"最常见的原因。
 */
class ModScannerTest {

    private static void writeJar(Path dir, String name, String entryName, String content)
            throws IOException {
        Files.createDirectories(dir);
        try (OutputStream out = Files.newOutputStream(dir.resolve(name));
             ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(entryName));
            zip.write(content.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }

    private static String fabricMod(String id, String version, String dependsJson) {
        return """
                { "schemaVersion": 1, "id": "%s", "version": "%s", "name": "%s",
                  "depends": %s }
                """.formatted(id, version, id.toUpperCase(), dependsJson);
    }

    private static String forgeModsToml(String modId, String version, String dependencies) {
        return """
                modLoader="javafml"
                loaderVersion="[47,)"
                license="MIT"

                [[mods]]
                modId="%s"
                version="%s"
                displayName="%s Display"

                %s
                """.formatted(modId, version, modId, dependencies);
    }

    @Test
    void reportsMissingRequiredDependency(@TempDir Path tmp) throws IOException {
        Path mods = tmp.resolve("mods");
        writeJar(mods, "sodium.jar", "fabric.mod.json",
                fabricMod("sodium", "0.5.8", "{\"fabric-api\": \">=0.90\", \"minecraft\": \"1.20.1\"}"));

        ModScanner.Report report = ModScanner.scan(mods, "fabric");
        assertEquals(1, report.jarCount());
        assertEquals(1, report.recognisedMods());
        assertTrue(report.hasFatal());

        ModScanner.Issue issue = report.issues().stream()
                .filter(item -> item.kind() == ModScanner.Issue.Kind.MISSING_DEPENDENCY)
                .findFirst().orElseThrow();
        assertEquals(ModScanner.Issue.Severity.FATAL, issue.severity());
        assertTrue(issue.title().contains("fabric-api"), issue.title());
        assertTrue(issue.files().contains("sodium.jar"));
        // minecraft / java 这类平台依赖不能被当成"缺前置"
        assertFalse(issue.title().contains("minecraft"), issue.title());
    }

    @Test
    void satisfiedDependencyProducesNoIssue(@TempDir Path tmp) throws IOException {
        Path mods = tmp.resolve("mods");
        writeJar(mods, "fabric-api.jar", "fabric.mod.json", fabricMod("fabric-api", "0.92.0", "{}"));
        writeJar(mods, "sodium.jar", "fabric.mod.json",
                fabricMod("sodium", "0.5.8", "{\"fabric-api\": \">=0.90\"}"));

        ModScanner.Report report = ModScanner.scan(mods, "fabric");
        assertEquals(2, report.recognisedMods());
        assertFalse(report.hasFatal(), () -> "不应有致命问题：" + report.issues());
        assertTrue(report.issues().isEmpty(), () -> "不应有任何发现：" + report.issues());
    }

    @Test
    void detectsDuplicateModIds(@TempDir Path tmp) throws IOException {
        Path mods = tmp.resolve("mods");
        writeJar(mods, "jei-1.20.1.jar", "fabric.mod.json", fabricMod("jei", "15.2.0", "{}"));
        writeJar(mods, "jei-1.20.1-copy.jar", "fabric.mod.json", fabricMod("jei", "15.1.0", "{}"));

        ModScanner.Report report = ModScanner.scan(mods, "fabric");
        ModScanner.Issue issue = report.issues().stream()
                .filter(item -> item.kind() == ModScanner.Issue.Kind.DUPLICATE_MOD)
                .findFirst().orElseThrow();
        assertEquals(ModScanner.Issue.Severity.WARNING, issue.severity());
        assertTrue(issue.title().contains("jei"));
        assertTrue(issue.detail().contains("15.2.0") && issue.detail().contains("15.1.0"), issue.detail());
        assertEquals(2, issue.files().size());
    }

    @Test
    void detectsLoaderMismatch(@TempDir Path tmp) throws IOException {
        Path mods = tmp.resolve("mods");
        writeJar(mods, "sodium.jar", "fabric.mod.json", fabricMod("sodium", "0.5.8", "{}"));
        writeJar(mods, "create.jar", "META-INF/mods.toml",
                forgeModsToml("create", "0.5.1", ""));

        ModScanner.Report forgeInstance = ModScanner.scan(mods, "forge");
        ModScanner.Issue mismatch = forgeInstance.issues().stream()
                .filter(item -> item.kind() == ModScanner.Issue.Kind.LOADER_MISMATCH)
                .findFirst().orElseThrow();
        assertEquals(ModScanner.Issue.Severity.FATAL, mismatch.severity());
        assertTrue(mismatch.detail().contains("sodium.jar"), mismatch.detail());
        assertFalse(mismatch.detail().contains("create.jar"), "同加载器的模组不该被算作不一致");

        // 同一个目录在 Fabric 实例里应报 create.jar 不一致
        ModScanner.Report fabricInstance = ModScanner.scan(mods, "fabric");
        assertTrue(fabricInstance.issues().stream()
                        .anyMatch(item -> item.kind() == ModScanner.Issue.Kind.LOADER_MISMATCH
                                && item.detail().contains("create.jar")),
                () -> "Fabric 实例应提示 create.jar 格式不符：" + fabricInstance.issues());
    }

    @Test
    void parsesNeoForgeTomlDependencies(@TempDir Path tmp) throws IOException {
        Path mods = tmp.resolve("mods");
        String dependencies = """
                [[dependencies.examplemod]]
                modId="missinglib"
                mandatory=true
                versionRange="[1.0,)"
                ordering="NONE"
                side="BOTH"

                [[dependencies.examplemod]]
                modId="neoforge"
                mandatory=true
                """;
        writeJar(mods, "examplemod.jar", "META-INF/neoforge.mods.toml",
                forgeModsToml("examplemod", "2.0.0", dependencies));

        ModScanner.Report report = ModScanner.scan(mods, "neoforge");
        assertEquals(ModScanner.LoaderFormat.NEOFORGE, report.mods().get(0).format());
        ModScanner.Issue issue = report.issues().stream()
                .filter(item -> item.kind() == ModScanner.Issue.Kind.MISSING_DEPENDENCY)
                .findFirst().orElseThrow();
        assertTrue(issue.title().contains("missinglib"), issue.title());
        assertFalse(issue.title().contains("neoforge"), "平台依赖不该算缺前置");
    }

    @Test
    void unrecognisedJarIsReportedNotCrashed(@TempDir Path tmp) throws IOException {
        Path mods = tmp.resolve("mods");
        writeJar(mods, "random-library.jar", "META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n");
        // 一个彻底损坏的 jar（内容不是 zip）
        Files.writeString(mods.resolve("broken.jar"), "this is not a zip");

        ModScanner.Report report = ModScanner.scan(mods, "fabric");
        assertEquals(2, report.jarCount());
        assertEquals(0, report.recognisedMods());
        long unreadable = report.issues().stream()
                .filter(item -> item.kind() == ModScanner.Issue.Kind.UNREADABLE_JAR)
                .count();
        assertEquals(2, unreadable);
        assertFalse(report.hasFatal(), "坏包只算警告，不应误报为缺前置这类致命问题");
    }

    @Test
    void emptyOrMissingModsDirIsExplained(@TempDir Path tmp) {
        assertEquals(1, ModScanner.scan(tmp.resolve("absent"), "fabric").issues().size());
        assertEquals(ModScanner.Issue.Kind.NO_MODS,
                ModScanner.scan(tmp.resolve("absent"), "fabric").issues().get(0).kind());
        // 目录存在但没有 jar
        try {
            Files.createDirectories(tmp.resolve("empty"));
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        assertEquals(0, ModScanner.scan(tmp.resolve("empty"), "fabric").jarCount());
    }

    @Test
    void nonJarFilesAreIgnored(@TempDir Path tmp) throws IOException {
        Path mods = tmp.resolve("mods");
        writeJar(mods, "ok.jar", "fabric.mod.json", fabricMod("okmod", "1.0.0", "{}"));
        Files.writeString(mods.resolve("readme.txt"), "not a mod");
        Files.writeString(mods.resolve("mod.jar.disabled"), "disabled mod");

        ModScanner.Report report = ModScanner.scan(mods, "fabric");
        assertEquals(1, report.jarCount(), "只扫 .jar");
        assertEquals(1, report.recognisedMods());
    }
}
