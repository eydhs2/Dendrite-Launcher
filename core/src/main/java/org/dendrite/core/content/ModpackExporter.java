package org.dendrite.core.content;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.instance.Instance;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 把当前实例导出成 Modrinth `.mrpack`。
 *
 * <h2>为什么模组走 overrides 而不是 files[]</h2>
 *
 * `.mrpack` 的 {@code files[]} 要求每条都带**下载地址 + 哈希**。本地实例里的 jar 可能是
 * 玩家手动拖进来的、也可能来自任何来源，我们并不知道它们的原始下载地址。
 * 硬编一个地址只会导出一个别人装不上的包，所以这里把模组与配置放进
 * {@code overrides/}（打包进 zip），生成一个**在任何启动器上都能导入**的整合包——
 * 代价是体积变大。不伪造元数据，宁可大一点。
 *
 * <h2>默认不导出什么</h2>
 *
 * {@code saves/}（存档是私人东西）、{@code logs/}、{@code crash-reports/}、
 * {@code screenshots/}、{@code .mixin.out/} 默认都不打进去；
 * {@code includeSaves=true} 时才带上存档。
 */
public final class ModpackExporter {

    private static final Logger LOG = LoggerFactory.getLogger(ModpackExporter.class);

    /** 打包进 overrides 的目录（相对实例数据目录）。 */
    private static final List<String> DEFAULT_DIRS = List.of(
            "mods", "config", "resourcepacks", "shaderpacks", "defaultconfigs", "scripts");

    /** overrides 里额外带上的单文件。 */
    private static final List<String> DEFAULT_FILES = List.of(
            "options.txt", "servers.dat", "optionsof.txt", "iris.properties");

    /** 单个文件上限：超过就跳过并告警（防止误把几百 MB 的东西打进去）。 */
    private static final long MAX_FILE_BYTES = 64L * 1024 * 1024;

    /** 导出参数。 */
    public record ExportParams(
            String instanceId,
            Path outputFile,
            String packName,
            String packVersion,
            boolean includeSaves) {
    }

    /** 导出结果。 */
    public record Outcome(Path path, int fileCount, long bytes, List<String> warnings) {
    }

    private final GameDirectory game;
    private final org.dendrite.core.instance.InstanceStore instanceStore;

    public ModpackExporter(GameDirectory game, org.dendrite.core.instance.InstanceStore instanceStore) {
        this.game = game;
        this.instanceStore = instanceStore;
    }

    public Outcome export(ExportParams params) throws IOException {
        Instance instance = instanceStore.resolve(params.instanceId())
                .orElseThrow(() -> new IOException("实例不存在：" + params.instanceId()));
        Path dataDir = game.instanceDataDir(instance.versionId(), instance.isolation());
        if (!Files.isDirectory(dataDir)) {
            throw new IOException("实例数据目录不存在：" + dataDir);
        }

        List<String> warnings = new ArrayList<>();
        ModpackFacts facts = factsOf(instance, warnings);

        Path output = params.outputFile().toAbsolutePath();
        if (output.getParent() != null) {
            Files.createDirectories(output.getParent());
        }
        Path temp = output.resolveSibling(output.getFileName() + ".tmp");

        int fileCount = 0;
        try (OutputStream out = Files.newOutputStream(temp);
             ZipOutputStream zip = new ZipOutputStream(out)) {
            // 1. 索引
            zip.putNextEntry(new ZipEntry("modrinth.index.json"));
            zip.write(indexJson(params, facts).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();

            // 2. overrides
            List<Path> dirs = new ArrayList<>();
            DEFAULT_DIRS.forEach(name -> dirs.add(dataDir.resolve(name)));
            if (params.includeSaves()) {
                dirs.add(dataDir.resolve("saves"));
            }
            for (Path dir : dirs) {
                fileCount += writeDirectory(zip, dataDir, dir, warnings);
            }
            for (String fileName : DEFAULT_FILES) {
                Path file = dataDir.resolve(fileName);
                if (Files.isRegularFile(file)) {
                    if (writeFile(zip, dataDir, file, warnings)) {
                        fileCount++;
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            // 半成品不能留在用户目录里
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                LOG.debug("清理临时整合包失败：{}", temp);
            }
            throw e;
        }

        Files.move(temp, output, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        long bytes = Files.size(output);
        LOG.info("整合包已导出：{}（{} 个文件，{} 字节）", output, fileCount, bytes);
        return new Outcome(output, fileCount, bytes, List.copyOf(warnings));
    }

    /** 导出要用的版本事实（MC 版本 + 加载器）；包内可见以便离线测试。 */
    record ModpackFacts(String minecraftVersion, String loaderId, String loaderVersion) {
    }

    private ModpackFacts factsOf(Instance instance, List<String> warnings) throws IOException {
        Path versionJson = game.versionDir(instance.versionId())
                .resolve(instance.versionId() + ".json");
        String minecraftVersion = "";
        String loaderId = null;
        String loaderVersion = "";
        if (Files.isRegularFile(versionJson)) {
            JsonObject root = com.google.gson.JsonParser.parseString(
                    Files.readString(versionJson)).getAsJsonObject();
            // 继承链上的根版本才是 MC 版本
            minecraftVersion = root.has("inheritsFrom")
                    ? root.get("inheritsFrom").getAsString()
                    : (root.has("id") ? root.get("id").getAsString() : "");
            if (root.has("libraries") && root.get("libraries").isJsonArray()) {
                for (var element : root.getAsJsonArray("libraries")) {
                    if (!element.isJsonObject()) {
                        continue;
                    }
                    JsonObject library = element.getAsJsonObject();
                    if (!library.has("name")) {
                        continue;
                    }
                    String name = library.get("name").getAsString();
                    String[] parts = name.split(":");
                    if (parts.length < 3) {
                        continue;
                    }
                    String group = parts[0];
                    String artifact = parts[1];
                    String version = parts[2];
                    if (group.equals("net.fabricmc") && artifact.equals("fabric-loader")) {
                        loaderId = "fabric-loader";
                        loaderVersion = version;
                    } else if (group.equals("org.quiltmc") && artifact.equals("quilt-loader")) {
                        loaderId = "quilt-loader";
                        loaderVersion = version;
                    } else if (group.equals("net.neoforged") && artifact.equals("neoforge")) {
                        loaderId = "neoforge";
                        loaderVersion = version;
                    } else if (group.equals("net.minecraftforge") && artifact.equals("forge")) {
                        loaderId = "forge";
                        // Forge 的版本号形如 1.20.1-47.2.0；Modrinth 只要后半段
                        int dash = version.indexOf('-');
                        loaderVersion = dash > 0 ? version.substring(dash + 1) : version;
                    }
                }
            }
        }
        if (minecraftVersion.isBlank()) {
            // 版本 JSON 读不到就退回实例记录的 gameVersion（比失败好，用户能自己改）
            minecraftVersion = instance.versionId();
            warnings.add("读不到版本 JSON，整合包里的 Minecraft 版本按实例版本名填写："
                    + minecraftVersion);
        }
        if (loaderId == null) {
            warnings.add("这个实例没有加载器（原版），导出包里只声明 Minecraft 版本");
        }
        return new ModpackFacts(minecraftVersion, loaderId, loaderVersion);
    }

    /** 生成 {@code modrinth.index.json}（formatVersion=1）。 */
    /** 生成索引 JSON；包内可见以便离线测试。 */
    String indexJson(ExportParams params, ModpackFacts facts) {
        JsonObject root = new JsonObject();
        root.addProperty("formatVersion", 1);
        root.addProperty("game", "minecraft");
        root.addProperty("versionId", params.packVersion() == null || params.packVersion().isBlank()
                ? "1.0.0" : params.packVersion().trim());
        root.addProperty("name", params.packName() == null || params.packName().isBlank()
                ? "Dendrite 整合包" : params.packName().trim());
        root.addProperty("summary", "由 Dendrite Launcher 从本地实例导出；模组与配置在 overrides/ 中。");

        JsonObject dependencies = new JsonObject();
        dependencies.addProperty("minecraft", facts.minecraftVersion());
        if (facts.loaderId() != null && !facts.loaderVersion().isBlank()) {
            dependencies.addProperty(facts.loaderId(), facts.loaderVersion());
        }
        root.add("dependencies", dependencies);
        // 文件全部走 overrides：不伪造下载地址与哈希
        root.add("files", new JsonArray());
        return new GsonBuilder().setPrettyPrinting().create().toJson(root);
    }

    private int writeDirectory(ZipOutputStream zip, Path dataDir, Path dir, List<String> warnings)
            throws IOException {
        if (!Files.isDirectory(dir)) {
            return 0;
        }
        int count = 0;
        try (var stream = Files.walk(dir)) {
            for (Path file : stream.filter(Files::isRegularFile).toList()) {
                if (writeFile(zip, dataDir, file, warnings)) {
                    count++;
                }
            }
        }
        return count;
    }

    /** 写入 {@code overrides/<相对路径>}；返回是否真的写进去了。 */
    private boolean writeFile(ZipOutputStream zip, Path dataDir, Path file, List<String> warnings)
            throws IOException {
        long size;
        try {
            size = Files.size(file);
        } catch (IOException e) {
            warnings.add("读不到文件大小，已跳过：" + dataDir.relativize(file));
            return false;
        }
        if (size > MAX_FILE_BYTES) {
            warnings.add("文件超过 64 MiB，已跳过：" + dataDir.relativize(file));
            return false;
        }
        String relative = dataDir.relativize(file).toString().replace('\\', '/');
        if (relative.contains("..")) {
            warnings.add("路径异常，已跳过：" + relative);
            return false;
        }
        zip.putNextEntry(new ZipEntry("overrides/" + relative));
        try (InputStream in = Files.newInputStream(file)) {
            in.transferTo(zip);
        }
        zip.closeEntry();
        return true;
    }

    /** 供测试：把事实推断逻辑单独暴露出来（不写 zip）。 */
    static String[] loaderOf(String libraryName) {
        String[] parts = libraryName.split(":");
        if (parts.length < 3) {
            return null;
        }
        String key = (parts[0] + ":" + parts[1]).toLowerCase(Locale.ROOT);
        return switch (key) {
            case "net.fabricmc:fabric-loader" -> new String[]{"fabric-loader", parts[2]};
            case "org.quiltmc:quilt-loader" -> new String[]{"quilt-loader", parts[2]};
            case "net.neoforged:neoforge" -> new String[]{"neoforge", parts[2]};
            case "net.minecraftforge:forge" -> {
                int dash = parts[2].indexOf('-');
                yield new String[]{"forge", dash > 0 ? parts[2].substring(dash + 1) : parts[2]};
            }
            default -> null;
        };
    }

    /** 供测试。 */
    static List<String> defaultDirectories() {
        return DEFAULT_DIRS;
    }
}
