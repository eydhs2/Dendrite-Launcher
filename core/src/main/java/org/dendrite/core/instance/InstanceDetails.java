package org.dendrite.core.instance;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.LoaderKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * 从磁盘上的版本配置推断实例的展示信息（游戏版本、加载器、模组数）。
 *
 * <p>这些信息不单独存进实例配置——**以版本 JSON 为唯一事实来源**，
 * 避免出现"实例说自己是 Fabric，实际装的是 Forge"这种不一致。
 */
public final class InstanceDetails {

    private static final Logger LOG = LoggerFactory.getLogger(InstanceDetails.class);

    /**
     * @param gameVersion   原版版本号（例如 1.20.1）
     * @param loader        加载器类型
     * @param loaderVersion 加载器版本；空表示原版
     * @param modCount      mods 目录里的 .jar 数量
     */
    public record Details(String gameVersion, LoaderKind loader, String loaderVersion, int modCount) {
    }

    private InstanceDetails() {
    }

    public static Details resolve(GameDirectory game, Instance instance) {
        String versionId = instance.versionId();
        JsonObject versionJson = readVersionJson(game, versionId);

        String gameVersion = versionId;
        LoaderKind loader = LoaderKind.LOADER_KIND_VANILLA;
        String loaderVersion = "";

        if (versionJson != null) {
            if (versionJson.has("inheritsFrom")) {
                gameVersion = versionJson.get("inheritsFrom").getAsString();
            }
        }

        // 1) 先从版本 ID 推断（Fabric/Quilt/NeoForge 的 ID 自带版本信息，最可靠）
        String lower = versionId.toLowerCase(Locale.ROOT);
        if (lower.startsWith("fabric-loader-")) {
            loader = LoaderKind.LOADER_KIND_FABRIC;
            // fabric-loader-<loaderVer>-<gameVer>
            String rest = versionId.substring("fabric-loader-".length());
            int dash = rest.indexOf('-');
            if (dash > 0) {
                loaderVersion = rest.substring(0, dash);
                gameVersion = rest.substring(dash + 1);
            }
        } else if (lower.startsWith("quilt-loader-")) {
            loader = LoaderKind.LOADER_KIND_QUILT;
            String rest = versionId.substring("quilt-loader-".length());
            int dash = rest.indexOf('-');
            if (dash > 0) {
                loaderVersion = rest.substring(0, dash);
                gameVersion = rest.substring(dash + 1);
            }
        } else if (lower.startsWith("neoforge-")) {
            loader = LoaderKind.LOADER_KIND_NEOFORGE;
            loaderVersion = versionId.substring("neoforge-".length());
        } else if (lower.startsWith("forge-") || lower.contains("-forge-")) {
            loader = LoaderKind.LOADER_KIND_FORGE;
            int at = lower.indexOf("forge-");
            loaderVersion = versionId.substring(at + "forge-".length());
        } else if (lower.startsWith("legacyfabric")) {
            loader = LoaderKind.LOADER_KIND_LEGACY_FABRIC;
        } else if (lower.contains("optifine")) {
            loader = LoaderKind.LOADER_KIND_OPTIFINE;
        }

        // 2) 版本 ID 认不出来时，用库声明兜底（覆盖用户自定义命名的版本）
        if (loader == LoaderKind.LOADER_KIND_VANILLA && versionJson != null) {
            JsonObject detected = detectFromLibraries(versionJson);
            if (detected != null) {
                loader = LoaderKind.forNumber(detected.get("kind").getAsInt());
                loaderVersion = detected.get("version").getAsString();
            }
        }

        return new Details(gameVersion, loader, loaderVersion, countMods(game, instance));
    }

    /** 从 libraries 里的坐标识别加载器。 */
    private static JsonObject detectFromLibraries(JsonObject versionJson) {
        if (!versionJson.has("libraries")) {
            return null;
        }
        for (JsonElement element : versionJson.getAsJsonArray("libraries")) {
            if (!element.isJsonObject()) {
                continue;
            }
            JsonObject library = element.getAsJsonObject();
            if (!library.has("name")) {
                continue;
            }
            String name = library.get("name").getAsString();
            JsonObject result = matchLibrary(name);
            if (result != null) {
                return result;
            }
        }
        return null;
    }

    private static JsonObject matchLibrary(String coordinate) {
        // coordinate 形如 net.fabricmc:fabric-loader:0.19.5
        String[] parts = coordinate.split(":");
        if (parts.length < 3) {
            return null;
        }
        String artifact = parts[1];
        String version = parts[2];
        LoaderKind kind = switch (artifact) {
            case "fabric-loader" -> LoaderKind.LOADER_KIND_FABRIC;
            case "quilt-loader" -> LoaderKind.LOADER_KIND_QUILT;
            case "forge" -> LoaderKind.LOADER_KIND_FORGE;
            case "neoforge" -> LoaderKind.LOADER_KIND_NEOFORGE;
            default -> null;
        };
        if (kind == null) {
            return null;
        }
        JsonObject result = new JsonObject();
        result.addProperty("kind", kind.getNumber());
        result.addProperty("version", version);
        return result;
    }

    private static JsonObject readVersionJson(GameDirectory game, String versionId) {
        Path json = game.versionJson(versionId);
        if (!Files.isRegularFile(json)) {
            return null;
        }
        try {
            return JsonParser.parseString(Files.readString(json, StandardCharsets.UTF_8))
                    .getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            LOG.debug("读取版本配置失败：{}（{}）", json, e.toString());
            return null;
        }
    }

    /** 统计实例 mods 目录里的 jar 数量（隔离模式下在 versions/&lt;id&gt;/mods）。 */
    static int countMods(GameDirectory game, Instance instance) {
        Path mods = game.modsDir(instance.versionId(), instance.isolation());
        if (!Files.isDirectory(mods)) {
            return 0;
        }
        try (var stream = Files.list(mods)) {
            return (int) stream
                    .filter(path -> path.getFileName().toString().endsWith(".jar"))
                    .count();
        } catch (IOException e) {
            LOG.debug("统计模组失败：{}", mods, e);
            return 0;
        }
    }
}
