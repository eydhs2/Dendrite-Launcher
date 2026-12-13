package org.dendrite.core.launch;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.dendrite.core.fs.GameDirectory;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 启动命令构造测试。
 *
 * <p>这些都是"错了游戏就起不来"的地方，所以用合成的版本 JSON 做精确断言。
 */
class LaunchCommandBuilderTest {

    private static final String PARENT_JSON = """
            {
              "id": "1.20.1",
              "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "assetIndex": { "id": "5", "sha1": "aaa", "size": 100 },
              "assets": "5",
              "libraries": [
                { "downloads": { "artifact": { "path": "org/ow2/asm/asm/9.10.1/asm-9.10.1.jar" } } },
                { "downloads": { "artifact": { "path": "com/mojang/logging/1.1.1/logging-1.1.1.jar" } },
                  "rules": [ { "action": "allow", "os": { "name": "windows" } } ] }
              ],
              "arguments": {
                "jvm": [
                  "-Djava.library.path=${natives_directory}",
                  "-cp", "${classpath}",
                  { "rules": [ { "action": "allow", "os": { "name": "osx" } } ],
                    "value": "-XstartOnFirstThread" }
                ],
                "game": [
                  "--username", "${auth_player_name}",
                  "--version", "${version_name}",
                  "--gameDir", "${game_directory}",
                  "--uuid", "${auth_uuid}"
                ]
              }
            }
            """;

    private static final String CHILD_JSON = """
            {
              "id": "fabric-loader-0.19.5-1.20.1",
              "inheritsFrom": "1.20.1",
              "mainClass": "net.fabricmc.loader.impl.launch.knot.KnotClient",
              "libraries": [
                { "downloads": { "artifact": { "path": "net/fabricmc/fabric-loader/0.19.5/fabric-loader-0.19.5.jar" } } }
              ],
              "arguments": {
                "game": [ "--fabric.skipMcProvider" ]
              }
            }
            """;

    /**
     * 26.x（Mojang 2026 新格式）版本 JSON：实测自 26.4。与 1.20.1 的差异都在这里体现：
     * {@code javaVersion.majorVersion=25}、新增 {@code arguments.default-user-jvm}、
     * {@code ${natives_directory}} 后面带子目录（游戏自行解压 lwjgl/jna/netty 原生库）、
     * {@code --clientId/--xuid} 参数。
     */
    private static final String VERSION_26X = """
            {
              "id": "26.4",
              "type": "release",
              "mainClass": "net.minecraft.client.main.Main",
              "javaVersion": { "component": "java-runtime-epsilon", "majorVersion": 25 },
              "assetIndex": { "id": "36", "sha1": "d6b9", "size": 626816 },
              "assets": "36",
              "libraries": [
                { "downloads": { "artifact": { "path": "org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar" } } }
              ],
              "arguments": {
                "default-user-jvm": [
                  { "value": [ "-XX:ErgoHeapSizeLimit=4G", "-XX:MaxRAMPercentage=25" ] }
                ],
                "jvm": [
                  "-XX:StackShadowPages=32",
                  "--enable-native-access=ALL-UNNAMED",
                  "-Djava.library.path=${natives_directory}/java",
                  "-Djna.tmpdir=${natives_directory}/jna",
                  "-Dorg.lwjgl.system.SharedLibraryExtractPath=${natives_directory}/lwjgl",
                  "-Dio.netty.native.workdir=${natives_directory}/netty",
                  "-Dminecraft.launcher.brand=${launcher_name}",
                  "-cp", "${classpath}"
                ],
                "game": [
                  "--username", "${auth_player_name}",
                  "--version", "${version_name}",
                  "--gameDir", "${game_directory}",
                  "--assetsDir", "${assets_root}",
                  "--assetIndex", "${assets_index_name}",
                  "--uuid", "${auth_uuid}",
                  "--accessToken", "${auth_access_token}",
                  "--clientId", "${clientid}",
                  "--xuid", "${auth_xuid}",
                  "--versionType", "${version_type}"
                ]
              }
            }
            """;

    /** 准备一个最小可用的数据目录：版本 JSON + 空库文件 + natives 目录。 */
    private static void prepare(Path dataRoot, String versionId, String json) throws Exception {
        Path dir = dataRoot.resolve("versions").resolve(versionId);
        Files.createDirectories(dir);
        Files.writeString(dir.resolve(versionId + ".json"), json, StandardCharsets.UTF_8);
    }

    private static void touchLibrary(Path dataRoot, String relativePath) throws Exception {
        Path jar = dataRoot.resolve("libraries").resolve(relativePath);
        Files.createDirectories(jar.getParent());
        Files.writeString(jar, "fake-jar", StandardCharsets.UTF_8);
    }

    /** 版本本体 jar：游戏主类住在里面，缺了会 ClassNotFoundException。 */
    private static void touchVersionJar(Path dataRoot, String versionId) throws Exception {
        Path jar = dataRoot.resolve("versions").resolve(versionId).resolve(versionId + ".jar");
        Files.createDirectories(jar.getParent());
        Files.writeString(jar, "fake-client-jar", StandardCharsets.UTF_8);
    }

    private static LaunchCommandBuilder.LaunchSpec spec(String versionId) {
        return new LaunchCommandBuilder.LaunchSpec(
                versionId, GameDirectory.Isolation.ISOLATED, "C:/jdk21/bin/java.exe",
                4096, 512,
                List.of("-XX:+UseG1GC"),
                List.of("--width", "1280"),
                "Steve", "uuid-1234", "token-abc", "msa",
                1280, 720, "", LaunchMark.create(versionId, versionId));
    }

    @Test
    void buildsClasspathAndArgumentsForVanilla(@TempDir Path dataRoot) throws Exception {
        prepare(dataRoot, "1.20.1", PARENT_JSON);
        touchVersionJar(dataRoot, "1.20.1");
        touchLibrary(dataRoot, "org/ow2/asm/asm/9.10.1/asm-9.10.1.jar");
        touchLibrary(dataRoot, "com/mojang/logging/1.1.1/logging-1.1.1.jar");

        LaunchCommandBuilder.Built built = LaunchCommandBuilder.build(GameDirectory.of(dataRoot),
                spec("1.20.1"));

        List<String> command = built.command();
        assertEquals("net.minecraft.client.main.Main", built.mainClass());
        assertEquals(3, built.classpath().size(), "client jar + 两条库");
        assertTrue(built.classpath().get(0).getFileName().toString().equals("1.20.1.jar"),
                "版本本体 jar 必须排在类路径第一位，否则主类找不到：" + built.classpath());
        assertEquals("5", built.assetsIndexName());
        assertEquals("1.20.1", built.rootVersionId());

        assertTrue(command.get(0).endsWith("java.exe"), "第一条必须是 java 可执行文件");
        assertTrue(command.contains("-Xmx4096M"), "必须带上最大内存");
        assertTrue(command.contains("-Xms512M"), "必须带上初始内存");
        assertTrue(command.contains("-XX:+UseG1GC"), "用户追加的 JVM 参数必须保留");

        // 占位符必须全部替换
        assertTrue(command.stream().anyMatch(a -> a.equals("--username")));
        assertTrue(command.contains("Steve"));
        assertTrue(command.contains("uuid-1234"));
        assertFalse(command.stream().anyMatch(a -> a.contains("${")),
                "命令里不得残留未替换的占位符：" + command);

        // macOS 专属参数不应出现在非 macOS 平台
        if (!"osx".equals(OsRules.currentOsName())) {
            assertFalse(command.contains("-XstartOnFirstThread"), "os 规则必须生效");
        }

        // 类路径要用平台分隔符拼成一个参数
        assertTrue(command.contains(String.join(java.io.File.pathSeparator,
                built.classpath().stream().map(Path::toString).toList())));
    }

    @Test
    void mergesInheritsFromChildOverParent(@TempDir Path dataRoot) throws Exception {
        prepare(dataRoot, "1.20.1", PARENT_JSON);
        prepare(dataRoot, "fabric-loader-0.19.5-1.20.1", CHILD_JSON);
        touchVersionJar(dataRoot, "1.20.1");
        touchLibrary(dataRoot, "org/ow2/asm/asm/9.10.1/asm-9.10.1.jar");
        touchLibrary(dataRoot, "com/mojang/logging/1.1.1/logging-1.1.1.jar");
        touchLibrary(dataRoot, "net/fabricmc/fabric-loader/0.19.5/fabric-loader-0.19.5.jar");

        LaunchCommandBuilder.Built built = LaunchCommandBuilder.build(GameDirectory.of(dataRoot),
                spec("fabric-loader-0.19.5-1.20.1"));

        // 子版本的 mainClass 优先
        assertEquals("net.fabricmc.loader.impl.launch.knot.KnotClient", built.mainClass());
        // 类路径 = 根版本 client jar + 子 1 + 父 2
        assertEquals(4, built.classpath().size(), "继承链上的库必须合并：" + built.classpath());
        assertTrue(built.classpath().get(0).toString().endsWith("1.20.1.jar"),
                "根版本 jar 必须排第一：" + built.classpath());
        assertTrue(built.classpath().get(1).toString().contains("fabric-loader"),
                "子版本库应紧跟在 client jar 之后、父版本库之前");
        // 父版本的 assetIndex 被继承
        assertEquals("5", built.assetsIndexName());
        // 构造时版本名用子版本 ID
        assertTrue(built.command().contains("fabric-loader-0.19.5-1.20.1"));
        assertTrue(built.command().contains("--fabric.skipMcProvider"),
                "子版本追加的游戏参数必须保留");
        // natives 目录应指向根版本的目录
        assertTrue(built.nativesDirectory().toString().contains("1.20.1-natives"),
                "natives 应取自根版本：" + built.nativesDirectory());
    }

    @Test
    void addsServerArgumentsWhenRequested(@TempDir Path dataRoot) throws Exception {
        prepare(dataRoot, "1.20.1", PARENT_JSON);
        touchLibrary(dataRoot, "org/ow2/asm/asm/9.10.1/asm-9.10.1.jar");
        touchLibrary(dataRoot, "com/mojang/logging/1.1.1/logging-1.1.1.jar");

        LaunchCommandBuilder.LaunchSpec base = spec("1.20.1");
        LaunchCommandBuilder.LaunchSpec withServer = new LaunchCommandBuilder.LaunchSpec(
                base.versionId(), base.isolation(), base.javaPath(), base.maxMemoryMb(),
                base.minMemoryMb(), base.extraJvmArgs(), base.extraGameArgs(), base.username(),
                base.uuid(), base.accessToken(), base.userType(), base.width(), base.height(),
                "mc.example.com:25565", base.mark());

        List<String> command = LaunchCommandBuilder.build(GameDirectory.of(dataRoot), withServer).command();
        int serverIndex = command.indexOf("--server");
        assertTrue(serverIndex > 0, "应追加 --server 参数");
        // 顺序必须是 --server <host> --port <port>，这是 Minecraft 客户端的 CLI 约定
        assertEquals("mc.example.com", command.get(serverIndex + 1));
        assertEquals("--port", command.get(serverIndex + 2));
        assertEquals("25565", command.get(serverIndex + 3));
    }

    @Test
    void failsWhenVersionJsonMissing(@TempDir Path dataRoot) {
        assertThrows(java.io.IOException.class, () -> LaunchCommandBuilder.build(GameDirectory.of(dataRoot),
                spec("not-installed")));
    }

    @Test
    void substituteLeavesUnknownPlaceholdersVisible() {
        Map<String, String> values = new HashMap<>(Map.of("auth_player_name", "Steve"));
        assertEquals("Steve", LaunchCommandBuilder.substitute("${auth_player_name}", values));
        // 未知占位符保留原样，便于发现规则漏项
        assertEquals("${unknown_key}", LaunchCommandBuilder.substitute("${unknown_key}", values));
    }

    @Test
    void injectsBrandAndLaunchMarkIntoJvmArgs(@TempDir Path dataRoot) throws Exception {
        prepare(dataRoot, "1.20.1", PARENT_JSON);
        touchVersionJar(dataRoot, "1.20.1");
        touchLibrary(dataRoot, "org/ow2/asm/asm/9.10.1/asm-9.10.1.jar");
        touchLibrary(dataRoot, "com/mojang/logging/1.1.1/logging-1.1.1.jar");

        LaunchMark mark = LaunchMark.create("demo-instance", "1.20.1");
        List<String> command = LaunchCommandBuilder.build(GameDirectory.of(dataRoot),
                spec("1.20.1").withMark(mark)).command();

        // 署名：Minecraft 官方约定的品牌参数
        assertTrue(command.contains("-Dminecraft.launcher.brand=Dendrite Launcher"),
                "必须写入品牌署名：" + command);
        assertTrue(command.contains("-Dminecraft.launcher.version=" + LauncherBrand.VERSION),
                "必须写入品牌版本");
        assertTrue(command.contains("-Dminecraft.launcher.brand.url=" + LauncherBrand.URL));

        // 标记：我们自己的命名空间 + 唯一 sessionId
        assertTrue(command.contains("-Ddendrite.launcher.session=" + mark.sessionId()));
        assertTrue(command.contains("-Ddendrite.launcher.brand=Dendrite Launcher"));
        assertTrue(command.contains("-Ddendrite.launcher.instance=demo-instance"));
        assertTrue(command.contains("-Ddendrite.launcher.signature=" + LauncherBrand.SIGNATURE));

        // 署名必须出现在主类之前（JVM 参数位置），否则不会生效
        int mainClassIndex = command.indexOf("net.minecraft.client.main.Main");
        int brandIndex = -1;
        for (int i = 0; i < command.size(); i++) {
            if (command.get(i).startsWith("-Dminecraft.launcher.brand=")) {
                brandIndex = i;
                break;
            }
        }
        assertTrue(brandIndex >= 1, "应能在命令里找到品牌署名");
        assertTrue(brandIndex < mainClassIndex,
                "署名必须位于 mainClass 之前（brand=" + brandIndex
                        + ", mainClass=" + mainClassIndex + "）");
    }

    @Test
    void forgeKeepsModuleArgumentsAndIgnoresActualVanillaJar(@TempDir Path dataRoot) throws Exception {
        String id = "1.20.1-forge-47.4.28";
        prepare(dataRoot, "1.20.1", PARENT_JSON);
        prepare(dataRoot, id, bootstrapJson("1.1.2", "net.minecraftforge", "forge-", "1.20.1"));
        touchVersionJar(dataRoot, "1.20.1");
        touchLibrary(dataRoot, "cpw/mods/bootstraplauncher/1.1.2/bootstraplauncher-1.1.2.jar");
        touchLibrary(dataRoot, "net/minecraft/client/1.20.1/client-1.20.1-extra.jar");
        var built = LaunchCommandBuilder.build(GameDirectory.of(dataRoot), spec(id));
        var command = built.command();
        assertTrue(built.classpath().stream().anyMatch(p -> p.endsWith("client-1.20.1-extra.jar")),
                "client-extra 坐标库必须进入 classpath");
        String ignore = command.stream().filter(s -> s.startsWith("-DignoreList=")).findFirst().orElseThrow();
        assertTrue(List.of(ignore.substring(13).split(",")).contains("1.20.1.jar"),
                "排除的必须是实际原版 jar，不是 Forge 子版本名：" + ignore);
        assertEquals(1, command.stream().filter(s -> s.startsWith("-DignoreList=")).count());
        int cp = command.indexOf("-cp");
        int module = command.indexOf("-p");
        int opens = command.indexOf("--add-opens");
        assertTrue(cp < module && module < opens && opens < command.indexOf(built.mainClass()),
                "父参数 → 子参数，模块参数始终在 mainClass 前");
        assertEquals(dataRoot.resolve("libraries/cpw/mods/bootstraplauncher/1.1.2/bootstraplauncher-1.1.2.jar"),
                Path.of(command.get(module + 1)));
        assertEquals("java.base/java.util.jar=cpw.mods.securejarhandler", command.get(opens + 1));
        assertFalse(command.stream().anyMatch(s -> s.contains("${")));
    }

    @Test
    void legacyBootstrapIgnoresOnlyMatchingFilesNotParentPath(@TempDir Path temp) throws Exception {
        Path dataRoot = temp.resolve("forge-client-extra-asm-path");
        prepare(dataRoot, "1.20.1", PARENT_JSON);
        prepare(dataRoot, "legacy-forge", bootstrapJson("0.1.16", "net.minecraftforge", "forge-", "1.20.1"));
        touchVersionJar(dataRoot, "1.20.1");
        touchLibrary(dataRoot, "cpw/mods/bootstraplauncher/0.1.16/bootstraplauncher-0.1.16.jar");
        touchLibrary(dataRoot, "net/minecraft/client/1.20.1/client-1.20.1-extra.jar");
        touchLibrary(dataRoot, "com/mojang/logging/1.1.1/logging-1.1.1.jar");
        var built = LaunchCommandBuilder.build(GameDirectory.of(dataRoot), spec("legacy-forge"));
        String ignore = built.command().stream().filter(s -> s.startsWith("-DignoreList=")).findFirst().orElseThrow();
        var paths = List.of(ignore.substring(13).split(","));
        assertTrue(paths.contains(dataRoot.resolve("versions/1.20.1/1.20.1.jar").toString()));
        assertTrue(paths.contains(dataRoot.resolve("libraries/cpw/mods/bootstraplauncher/0.1.16/bootstraplauncher-0.1.16.jar").toString()));
        assertFalse(paths.stream().anyMatch(s -> s.endsWith("logging-1.1.1.jar")),
                "父目录含 ignore token 不能误排普通库");
    }

    @Test
    void neoForgeKeepsClientExtraAndAppendsPrimaryJar(@TempDir Path dataRoot) throws Exception {
        prepare(dataRoot, "1.21.1", PARENT_JSON.replace("1.20.1", "1.21.1"));
        prepare(dataRoot, "neoforge-21.1.1", bootstrapJson("2.0.2", "net.neoforged", "neoforge-", "1.21.1"));
        touchVersionJar(dataRoot, "1.21.1");
        touchLibrary(dataRoot, "net/minecraft/client/1.21.1/client-1.21.1-extra.jar");
        var built = LaunchCommandBuilder.build(GameDirectory.of(dataRoot), spec("neoforge-21.1.1"));
        assertTrue(built.classpath().stream().anyMatch(p -> p.endsWith("client-1.21.1-extra.jar")));
        assertTrue(built.command().stream().anyMatch(s -> s.startsWith("-DignoreList=") && s.endsWith(",1.21.1.jar")));
    }

    @Test
    void javaRequirementUsesInheritedMetadataNotLoaderDirectory(@TempDir Path dataRoot) throws Exception {
        prepare(dataRoot, "1.20.1", PARENT_JSON);
        prepare(dataRoot, "fabric-loader-0.19.5-1.20.1", CHILD_JSON);
        assertEquals(17, LaunchCommandBuilder.requiredJavaMajor(dataRoot.resolve("versions"), "fabric-loader-0.19.5-1.20.1"));
        JsonObject parent = JsonParser.parseString(PARENT_JSON).getAsJsonObject();
        parent.add("javaVersion", JsonParser.parseString("{\"majorVersion\":21}"));
        prepare(dataRoot, "1.20.1", parent.toString());
        assertEquals(21, LaunchCommandBuilder.requiredJavaMajor(dataRoot.resolve("versions"), "fabric-loader-0.19.5-1.20.1"));
    }

    private static String bootstrapJson(String bootstrap, String group, String prefix, String mc) {
        return """
                {
                  "inheritsFrom":"%s", "mainClass":"cpw.mods.bootstraplauncher.BootstrapLauncher",
                  "libraries":[
                    {"name":"cpw.mods:bootstraplauncher:%s"},
                    {"name":"%s:fmlloader:test"},
                    {"name":"net.minecraft:client:%s:extra"}
                  ],
                  "arguments":{"jvm":[
                    "-DignoreList=bootstraplauncher,client-extra,%s,${version_name}.jar",
                    "-p","${library_directory}/cpw/mods/bootstraplauncher/%s/bootstraplauncher-%s.jar",
                    "--add-opens","java.base/java.util.jar=cpw.mods.securejarhandler"
                  ]}
                }
                """.formatted(mc, bootstrap, group, mc, prefix, bootstrap, bootstrap);
    }

    @Test
    void builds26xCommandWithNativeSubdirectoriesAndNewArguments(@TempDir Path dataRoot) throws Exception {
        prepare(dataRoot, "26.4", VERSION_26X);
        touchVersionJar(dataRoot, "26.4");
        touchLibrary(dataRoot, "org/lwjgl/lwjgl/3.4.3/lwjgl-3.4.3.jar");

        LaunchCommandBuilder.Built built =
                LaunchCommandBuilder.build(GameDirectory.of(dataRoot), spec("26.4"));
        List<String> command = built.command();

        // 26.x 的 javaVersion 必须被识别（Java 21 不够，要 25）
        assertEquals(25, LaunchCommandBuilder.requiredJavaMajor(
                dataRoot.resolve("versions"), "26.4"));
        // 资源索引要传给游戏，否则资源加载失败
        assertEquals("36", built.assetsIndexName());
        int indexAt = command.indexOf("--assetIndex");
        assertTrue(indexAt > 0, "26.x 需要 --assetIndex：" + command);
        assertEquals("36", command.get(indexAt + 1));
        // 26.x 新增参数不能丢
        assertTrue(command.contains("--clientId"), "26.x 需要 --clientId：" + command);
        assertTrue(command.contains("--xuid"), "26.x 需要 --xuid：" + command);
        // natives 子目录必须被替换成真实路径（游戏据此解压 lwjgl/jna/netty 原生库）
        assertTrue(command.stream().anyMatch(a -> a.replace('\\', '/')
                        .startsWith("-Dorg.lwjgl.system.SharedLibraryExtractPath=")
                        && a.replace('\\', '/').endsWith("/lwjgl")),
                "26.x 的 lwjgl 解压目录必须替换：" + command);
        assertTrue(command.stream().anyMatch(a -> a.replace('\\', '/')
                        .startsWith("-Djna.tmpdir=")
                        && a.replace('\\', '/').endsWith("/jna")),
                "26.x 的 jna 临时目录必须替换：" + command);
        assertTrue(command.stream().anyMatch(a -> a.replace('\\', '/')
                        .startsWith("-Djava.library.path=")
                        && a.replace('\\', '/').endsWith("/java")),
                "26.x 的 java.library.path 必须指向 natives 子目录：" + command);
        // default-user-jvm 是官方启动器专用的"用户 JVM 默认值"，不能混进我们的命令行
        assertFalse(command.stream().anyMatch(a -> a.contains("ErgoHeapSizeLimit")),
                "default-user-jvm 不应进入命令行：" + command);
        // 任何自造占位符都不能残留
        assertFalse(command.stream().anyMatch(a -> a.contains("${")),
                "不得残留未替换的占位符：" + command);
        // 品牌署名仍在主类之前
        assertTrue(command.indexOf("-Dminecraft.launcher.brand=Dendrite Launcher")
                        < command.indexOf("net.minecraft.client.main.Main"),
                "署名必须在 mainClass 之前");
    }

    @Test
    void osRulesHonourAllowAndDisallow() {
        JsonObject allowWindows = JsonParser.parseString(
                "{\"rules\":[{\"action\":\"allow\",\"os\":{\"name\":\"windows\"}}]}").getAsJsonObject();
        JsonObject allowAll = JsonParser.parseString("{}").getAsJsonObject();
        JsonObject denyWindows = JsonParser.parseString(
                "{\"rules\":[{\"action\":\"allow\"},{\"action\":\"disallow\",\"os\":{\"name\":\"windows\"}}]}")
                .getAsJsonObject();

        assertTrue(OsRules.isAllowed(allowAll), "无 rules 即始终启用");
        assertEquals("windows".equals(OsRules.currentOsName()), OsRules.isAllowed(allowWindows),
                "仅 windows 规则应只在本机是 windows 时启用");
        assertEquals(!"windows".equals(OsRules.currentOsName()), OsRules.isAllowed(denyWindows),
                "disallow 必须能覆盖前面的 allow");
    }
}
