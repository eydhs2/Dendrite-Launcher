package org.dendrite.core.install;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.launch.OsRules;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 已安装游戏文件的完整性检查。
 *
 * <p>两条链路共用同一份判定：
 * <ol>
 *   <li><b>安装收尾</b>——下载报告成功不代表磁盘上真的齐了；资源对象曾因
 *       「失败只计数不报错」出现过"安装成功但缺 5044 个资源、一启动就崩"。收尾必须核对；</li>
 *   <li><b>启动前自检</b>——开游戏之前先把必然崩的情况挡下来，给出可操作的中文原因
 *       （而不是让玩家看到"游戏退出码 1"）。</li>
 * </ol>
 *
 * <p>校验口径与启动/安装完全一致：库按 {@code rules} + 架构过滤后再看磁盘，
 * 资源按 {@code assetIndex} 的对象表逐个确认存在、且大小与索引一致。
 * 这里只做存在性与大小检查，SHA1 已由下载器在落盘时校验（避免每次启动都重读几百 MB）。
 */
public final class GameFilesVerifier {

    private static final Logger LOG = LoggerFactory.getLogger(GameFilesVerifier.class);

    /** 报告里最多列出多少个缺失条目（完整数量仍在 total/missing 字段里）。 */
    private static final int SAMPLE_LIMIT = 8;

    /**
     * 检查结果。
     *
     * @param clientJarPath      实际使用的版本本体 jar
     * @param clientJarPresent   jar 是否存在且非空
     * @param librariesTotal     当前平台启用的库总数
     * @param missingLibraries   缺失的库（相对路径，最多 {@value #SAMPLE_LIMIT} 条）
     * @param assetsTotal        资源对象总数（索引里声明）；0 表示该版本没有资源索引
     * @param assetsMissing      磁盘上缺失的资源对象数
     * @param missingAssetSamples 缺失资源样例（hash 前缀）
     * @param assetsIndexId      资源索引 id；空串表示版本没有 assetIndex
     * @param assetsIndexMissing 资源索引 JSON 本身不存在
     */
    public record Report(Path clientJarPath, boolean clientJarPresent,
                         int librariesTotal, int librariesMissing,
                         List<String> missingLibraries,
                         int assetsTotal, int assetsMissing, List<String> missingAssetSamples,
                         String assetsIndexId, boolean assetsIndexMissing) {

        /** 客户端 jar、库、资源对象是否都齐全。 */
        public boolean complete() {
            return clientJarPresent && librariesMissing == 0
                    && assetsMissing == 0 && !assetsIndexMissing;
        }
    }

    /** 库缺失详情（完整列表，供启动自检给用户看前几条）。 */
    public record LibraryScan(int total, List<String> missing) {
    }

    private GameFilesVerifier() {
    }

    /**
     * 执行完整性检查。
     *
     * @param game        游戏目录
     * @param clientJar   版本本体 jar（可能为 null：由调用方说明）
     * @param versionJson 已合并的版本 JSON（含 inheritsFrom 链）
     */
    public static Report verify(GameDirectory game, Path clientJar, JsonObject versionJson) {
        boolean clientPresent = clientJar != null && Files.isRegularFile(clientJar)
                && sizeOf(clientJar) > 0;
        LibraryScan libraries = scanLibraries(game, versionJson);
        List<String> missingLibraries = new ArrayList<>();
        for (String missing : libraries.missing()) {
            if (missingLibraries.size() >= SAMPLE_LIMIT) {
                break;
            }
            missingLibraries.add(missing);
        }

        String assetsIndexId = "";
        if (versionJson.has("assetIndex") && !versionJson.get("assetIndex").isJsonNull()) {
            assetsIndexId = versionJson.getAsJsonObject("assetIndex").get("id").getAsString();
        } else if (versionJson.has("assets") && !versionJson.get("assets").isJsonNull()) {
            assetsIndexId = versionJson.get("assets").getAsString();
        }

        int assetsTotal = 0;
        int assetsMissing = 0;
        List<String> assetSamples = new ArrayList<>();
        boolean indexMissing = false;
        if (!assetsIndexId.isBlank() && !"legacy".equals(assetsIndexId)) {
            Path indexFile = game.assetIndexesDir().resolve(assetsIndexId + ".json");
            if (!Files.isRegularFile(indexFile)) {
                indexMissing = true;
                // 索引缺失时用版本 JSON 的 assetIndex.size 作为总数提示（若声明了）
                if (versionJson.has("assetIndex")
                        && versionJson.getAsJsonObject("assetIndex").has("totalSize")) {
                    // 不知道对象数；保持 0，由调用方按"索引缺失"处理
                    LOG.debug("资源索引缺失：{}", indexFile);
                }
            } else {
                try {
                    JsonObject index = JsonParser.parseString(
                            Files.readString(indexFile, StandardCharsets.UTF_8)).getAsJsonObject();
                    List<AssetDownloader.Entry> entries = AssetDownloader.entries(index);
                    assetsTotal = entries.size();
                    for (AssetDownloader.Entry entry : entries) {
                        Path object = game.assetObjectsDir()
                                .resolve(entry.hash().substring(0, 2)).resolve(entry.hash());
                        if (!presentAndSized(object, entry.size())) {
                            assetsMissing++;
                            if (assetSamples.size() < SAMPLE_LIMIT) {
                                String hash = entry.hash();
                                assetSamples.add(hash.length() <= 8 ? hash : hash.substring(0, 8) + "…");
                            }
                        }
                    }
                } catch (IOException | RuntimeException e) {
                    LOG.warn("读取资源索引失败：{}（{}）", indexFile, e.toString());
                    indexMissing = true;
                }
            }
        }

        return new Report(clientJar, clientPresent, libraries.total(),
                libraries.missing().size(), List.copyOf(missingLibraries),
                assetsTotal, assetsMissing, List.copyOf(assetSamples), assetsIndexId, indexMissing);
    }

    /**
     * 扫描当前平台启用的库是否都在磁盘上。
     *
     * @return 总数与缺失的相对路径（相对 {@code libraries/}）
     */
    public static LibraryScan scanLibraries(GameDirectory game, JsonObject versionJson) {
        List<String> missing = new ArrayList<>();
        int total = 0;
        if (versionJson == null || !versionJson.has("libraries")) {
            return new LibraryScan(0, List.of());
        }
        Path librariesDir = game.librariesDir();
        for (JsonElement element : versionJson.getAsJsonArray("libraries")) {
            JsonObject library = element.getAsJsonObject();
            if (!OsRules.isAllowed(library)) {
                continue;
            }
            String name = library.has("name") && !library.get("name").isJsonNull()
                    ? library.get("name").getAsString() : "";
            // 新版 JSON 的 x64/arm64 natives 共用 allow/windows，必须再按坐标过滤架构
            if (!OsRules.archCompatible(name)) {
                continue;
            }
            String relativePath = artifactPath(library);
            if (relativePath == null) {
                continue;
            }
            total++;
            Path file = librariesDir.resolve(relativePath.replace('/', java.io.File.separatorChar));
            if (!Files.isRegularFile(file) || sizeOf(file) <= 0) {
                missing.add(relativePath);
            }
        }
        return new LibraryScan(total, List.copyOf(missing));
    }

    /** 库的落盘相对路径：`downloads.artifact.path` 优先，否则按 Maven 坐标推导。 */
    private static String artifactPath(JsonObject library) {
        JsonObject downloads = library.has("downloads")
                ? library.getAsJsonObject("downloads") : null;
        JsonObject artifact = downloads != null && downloads.has("artifact")
                ? downloads.getAsJsonObject("artifact") : null;
        if (artifact != null && artifact.has("path") && !artifact.get("path").isJsonNull()) {
            return artifact.get("path").getAsString();
        }
        // 只有坐标、没有下载元数据的库（安装器生成的 profile 里常见）
        if (library.has("name") && !library.has("natives")) {
            try {
                return org.dendrite.core.install.MavenCoords.parse(
                        library.get("name").getAsString()).relativePath();
            } catch (RuntimeException e) {
                return null;
            }
        }
        return null;
    }

    private static boolean presentAndSized(Path file, long expectedSize) {
        if (!Files.isRegularFile(file)) {
            return false;
        }
        if (expectedSize <= 0) {
            return true;
        }
        return sizeOf(file) == expectedSize;
    }

    private static long sizeOf(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return -1;
        }
    }

    /** 一行中文摘要（给日志 / 错误信息用）。 */
    public static String describe(Report report) {
        StringBuilder text = new StringBuilder();
        text.append("本体 .jar ").append(report.clientJarPresent() ? "存在" : "缺失");
        text.append("；库 ").append(report.librariesTotal() - report.librariesMissing())
                .append('/').append(report.librariesTotal());
        if (report.assetsIndexId().isBlank()) {
            text.append("；无资源索引");
        } else if (report.assetsIndexMissing()) {
            text.append("；资源索引 ").append(report.assetsIndexId()).append(" 缺失");
        } else {
            text.append("；资源 ").append(report.assetsTotal() - report.assetsMissing())
                    .append('/').append(report.assetsTotal());
        }
        return text.toString();
    }
}
