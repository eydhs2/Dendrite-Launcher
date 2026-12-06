package org.dendrite.core.launch;

import com.google.gson.JsonObject;
import org.dendrite.core.fs.GameDirectory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 启动路径的清单回退契约。
 *
 * <p>P0-B 之后列表里可能出现「清单名不是 &lt;id&gt;.json」的版本（HMCL/PCL/手动拷贝）。
 * 如果启动器仍然只认约定名，就会「列表能看到、点启动说找不到版本配置」。
 * 这里锁定 {@link LaunchCommandBuilder} 与扫描器共用同一套回退规则。
 */
class ManifestFallbackLaunchTest {

    @TempDir
    Path dataRoot;

    private Path versions() throws IOException {
        Path versions = dataRoot.resolve("versions");
        Files.createDirectories(versions);
        return versions;
    }

    @Test
    void loadMergedVersionReadsNonConventionalManifest() throws IOException {
        Path dir = versions().resolve("hand-made");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("my-launcher-profile.json"), """
                {
                  "id": "hand-made",
                  "mainClass": "net.minecraft.client.main.Main"
                }
                """, StandardCharsets.UTF_8);

        JsonObject merged = LaunchCommandBuilder.loadMergedVersion(versions(), "hand-made");

        assertEquals("net.minecraft.client.main.Main", merged.get("mainClass").getAsString());
    }

    @Test
    void loadMergedVersionResolvesFallbackParentManifest() throws IOException {
        Path parent = versions().resolve("1.20.1");
        Files.createDirectories(parent);
        Files.writeString(parent.resolve("renamed-parent.json"), """
                {
                  "id": "1.20.1",
                  "mainClass": "net.minecraft.client.main.Main",
                  "libraries": [ { "name": "org.ow2.asm:asm:9.10.1" } ]
                }
                """, StandardCharsets.UTF_8);
        Path child = versions().resolve("my-child");
        Files.createDirectories(child);
        Files.writeString(child.resolve("my-child.json"), """
                {
                  "id": "my-child",
                  "inheritsFrom": "1.20.1",
                  "mainClass": "com.example.ChildMain"
                }
                """, StandardCharsets.UTF_8);

        JsonObject merged = LaunchCommandBuilder.loadMergedVersion(versions(), "my-child");

        assertEquals("com.example.ChildMain", merged.get("mainClass").getAsString());
        assertEquals(1, merged.getAsJsonArray("libraries").size(),
                "父版本（回退清单）里的库必须合并进来");
    }

    @Test
    void buildUsesFallbackManifestAndSiblingJar() throws Exception {
        Path dir = versions().resolve("hand-made");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("profile.json"), """
                {
                  "id": "hand-made",
                  "mainClass": "net.minecraft.client.main.Main",
                  "arguments": {
                    "jvm": [ "-cp", "${classpath}" ],
                    "game": [ "--demo" ]
                  }
                }
                """, StandardCharsets.UTF_8);
        Files.write(dir.resolve("profile.jar"), new byte[0]);

        LaunchCommandBuilder.Built built = LaunchCommandBuilder.build(
                GameDirectory.of(dataRoot), spec("hand-made"));

        assertEquals("net.minecraft.client.main.Main", built.mainClass());
        assertEquals(1, built.classpath().size(), "类路径应包含 manifest 同名 sibling jar");
        assertEquals("profile.jar", built.classpath().get(0).getFileName().toString());
        assertFalse(built.command().stream().anyMatch(arg -> arg.contains("${")),
                "命令里不得残留占位符：" + built.command());
        assertTrue(built.command().contains("--demo"));
    }

    @Test
    void manifestJarFieldTakesPriorityOverSibling() throws Exception {
        // jar 字段指向「承载 client jar 的版本 ID」；这里 sibling 不存在，只有 jar 字段指向的能命中。
        Path manifestDir = versions().resolve("custom");
        Files.createDirectories(manifestDir);
        Files.writeString(manifestDir.resolve("custom.json"), """
                {
                  "id": "custom",
                  "mainClass": "net.minecraft.client.main.Main",
                  "jar": "1.20.1",
                  "arguments": { "jvm": [ "-cp", "${classpath}" ], "game": [] }
                }
                """, StandardCharsets.UTF_8);
        Path jarDir = versions().resolve("1.20.1");
        Files.createDirectories(jarDir);
        Files.write(jarDir.resolve("1.20.1.jar"), new byte[0]);

        LaunchCommandBuilder.Built built = LaunchCommandBuilder.build(
                GameDirectory.of(dataRoot), spec("custom"));

        assertEquals(1, built.classpath().size());
        assertEquals("1.20.1.jar", built.classpath().get(0).getFileName().toString(),
                "清单 jar 字段优先于 manifest 同名 sibling");
    }

    @Test
    void requiredJavaMajorReadsFallbackManifest() throws IOException {
        Path dir = versions().resolve("java-profile");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("weird-name.json"), """
                {
                  "id": "java-profile",
                  "mainClass": "net.minecraft.client.main.Main",
                  "javaVersion": { "component": "java-runtime-gamma", "majorVersion": 17 }
                }
                """, StandardCharsets.UTF_8);

        assertEquals(17, LaunchCommandBuilder.requiredJavaMajor(versions(), "java-profile"));
    }

    @Test
    void missingManifestStillFailsWithClearMessage() {
        IOException error = assertThrows(IOException.class,
                () -> LaunchCommandBuilder.loadMergedVersion(versions(), "does-not-exist"));
        assertTrue(error.getMessage().contains("找不到可用的版本配置"), error.getMessage());
    }

    @Test
    void conventionalManifestStillPreferred() throws IOException {
        Path dir = versions().resolve("1.20.1");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("1.20.1.json"),
                "{\"id\":\"1.20.1\",\"mainClass\":\"net.minecraft.client.main.Main\"}",
                StandardCharsets.UTF_8);
        // 干扰项：即使目录里还有别的 json，约定名必须优先。
        Files.writeString(dir.resolve("zzz-other.json"),
                "{\"id\":\"other\",\"mainClass\":\"com.other.Main\"}", StandardCharsets.UTF_8);

        JsonObject merged = LaunchCommandBuilder.loadMergedVersion(versions(), "1.20.1");

        assertEquals("net.minecraft.client.main.Main", merged.get("mainClass").getAsString());
    }

    private static LaunchCommandBuilder.LaunchSpec spec(String versionId) {
        return new LaunchCommandBuilder.LaunchSpec(
                versionId, GameDirectory.Isolation.ISOLATED, "C:/jdk21/bin/java.exe",
                4096, 512,
                List.of(),
                List.of(),
                "Steve", "uuid-1234", "token-abc", "msa",
                1280, 720, "", LaunchMark.create(versionId, versionId));
    }
}
