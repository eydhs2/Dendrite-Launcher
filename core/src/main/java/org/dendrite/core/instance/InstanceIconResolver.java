package org.dendrite.core.instance;

import org.dendrite.proto.v1.LoaderKind;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 独立的只读图标解析：不改配置，不信任扩展名，不让坏图标中断实例列表。
 *
 * <p>图标优先级（与计划 P0-B 契约一致，**不伪造**）：
 * 用户自定义 → 版本目录 {@code icon.*} → 加载器官方图形 → 无（UI 画版本色块）。
 * {@link Origin} 会如实告知「这一张图到底从哪来」，让 UI 能区分「真图标」与「兜底占位」。
 */
public final class InstanceIconResolver {
    static final int MAX_FILE_BYTES = 2 * 1024 * 1024;
    static final int MAX_DIMENSION = 4096;
    static final int ICON_SIZE = 128;
    private static final String RESOURCE_ROOT = "/assets/instance-icons/";
    private static final List<String> VERSION_ICONS = List.of(
            "icon.png", "icon.jpg", "icon.jpeg", "icon.bmp", "icon.gif");

    public record Icon(String dataUrl, String defaultKey) {
    }

    /** 图标的真实来源。 */
    public enum Origin {
        /** 用户自定义（叠加层 icon_path）。 */
        USER_CUSTOM,
        /** 版本目录内的 icon.png/jpg/...。 */
        DIRECTORY,
        /** 加载器自带的官方图形（Fabric/Forge/NeoForge/...）。 */
        LOADER,
        /** 没有真实图标（原版兜底 grass 也算这一类）：UI 应画版本色块。 */
        NONE
    }

    /** 解析结果：图标 + 来源。 */
    public record Resolved(Icon icon, Origin origin) {
    }

    /**
     * 类路径默认图形的解码缓存。
     *
     * <p>为什么要缓存：扫描优先后列表可能有 1000 个条目，每个条目都要默认图；
     * 不缓存就会把同一张 grass.png 解码 1000 次（实测是列表首屏的主要开销之一）。
     * 资源是只读常量，按 key 缓存安全。
     */
    private static final ConcurrentHashMap<String, String> RESOURCE_CACHE = new ConcurrentHashMap<>();

    private InstanceIconResolver() {
    }

    public static Icon resolveIcon(String iconPath, Path versionDir, LoaderKind loader) {
        return resolveWithOrigin(iconPath, versionDir, loader).icon();
    }

    /** 解析图标并如实标注来源（叠加层/扫描条目共用）。 */
    public static Resolved resolveWithOrigin(String iconPath, Path versionDir, LoaderKind loader) {
        return resolveWithOrigin(iconPath, versionDir, loader,
                key -> InstanceIconResolver.class.getResourceAsStream(RESOURCE_ROOT + key + ".png"),
                true);
    }

    static Icon resolveIcon(String iconPath, Path versionDir, LoaderKind loader,
                            Function<String, InputStream> resources) {
        return resolveWithOrigin(iconPath, versionDir, loader, resources, false).icon();
    }

    static Resolved resolveWithOrigin(String iconPath, Path versionDir, LoaderKind loader,
                                      Function<String, InputStream> resources,
                                      boolean cacheResources) {
        String key = defaultIconKey(loader);
        if (iconPath != null && !iconPath.isBlank()) {
            try {
                String data = readFile(Path.of(iconPath));
                if (!data.isEmpty()) {
                    return new Resolved(new Icon(data, key), Origin.USER_CUSTOM);
                }
            } catch (RuntimeException ignored) {
                // 无效路径同样按普通读取失败回退。
            }
        }
        if (versionDir != null) {
            for (String name : VERSION_ICONS) {
                String data = readFile(versionDir.resolve(name));
                if (!data.isEmpty()) {
                    return new Resolved(new Icon(data, key), Origin.DIRECTORY);
                }
            }
        }
        String data = cacheResources ? readResourceCached(resources, key)
                : readResource(resources, key);
        Origin origin = data.isEmpty() ? Origin.NONE : Origin.LOADER;
        if (data.isEmpty() && !key.equals("grass")) {
            data = cacheResources ? readResourceCached(resources, "grass")
                    : readResource(resources, "grass");
            origin = Origin.NONE;
        }
        if (key.equals("grass")) {
            // 原版兜底的 grass 是「版本类型色块」的替代，不算加载器真图标。
            origin = Origin.NONE;
        }
        return new Resolved(new Icon(data, key), origin);
    }

    private static String readResourceCached(Function<String, InputStream> resources, String key) {
        String cached = RESOURCE_CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        String data = readResource(resources, key);
        RESOURCE_CACHE.putIfAbsent(key, data);
        return data;
    }

    public static String defaultIconKey(LoaderKind loader) {
        if (loader == null) {
            return "grass";
        }
        return switch (loader) {
            case LOADER_KIND_FABRIC -> "fabric";
            case LOADER_KIND_FORGE -> "forge";
            case LOADER_KIND_NEOFORGE -> "neoforge";
            case LOADER_KIND_QUILT -> "quilt";
            case LOADER_KIND_OPTIFINE -> "optifine";
            case LOADER_KIND_LEGACY_FABRIC -> "legacyfabric";
            case LOADER_KIND_CLEANROOM -> "cleanroom";
            case LOADER_KIND_LITELOADER -> "chicken";
            default -> "grass";
        };
    }

    private static String readFile(Path path) {
        try {
            if (!Files.isRegularFile(path) || Files.size(path) > MAX_FILE_BYTES) {
                return "";
            }
            try (InputStream stream = Files.newInputStream(path)) {
                return readIcon(stream);
            }
        } catch (IOException | RuntimeException ignored) {
            return "";
        }
    }

    private static String readResource(Function<String, InputStream> resources, String key) {
        try (InputStream stream = resources.apply(key)) {
            return stream == null ? "" : readIcon(stream);
        } catch (IOException | RuntimeException ignored) {
            return "";
        }
    }

    private static String readIcon(InputStream stream) throws IOException {
        // 文件大小检查不能防止检查后变大；任何来源都只允许读取上限加一个哨兵字节。
        byte[] bytes = stream.readNBytes(MAX_FILE_BYTES + 1);
        if (bytes.length > MAX_FILE_BYTES || !hasImageSignature(bytes)) {
            return "";
        }
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                return "";
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || width > MAX_DIMENSION || height > MAX_DIMENSION) {
                    return "";
                }
                var params = reader.getDefaultReadParam();
                int sample = Math.max(1, Math.max(width, height) / ICON_SIZE);
                params.setSourceSubsampling(sample, sample, 0, 0);
                // GIF 只读取首帧，不枚举或解码后续帧。
                BufferedImage decoded = reader.read(0, params);
                if (decoded == null) {
                    return "";
                }
                double scale = Math.min(1.0, (double) ICON_SIZE / Math.max(width, height));
                BufferedImage icon = new BufferedImage(Math.max(1, (int) Math.round(width * scale)),
                        Math.max(1, (int) Math.round(height * scale)), BufferedImage.TYPE_INT_ARGB);
                Graphics2D graphics = icon.createGraphics();
                try {
                    graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                            RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    graphics.drawImage(decoded, 0, 0, icon.getWidth(), icon.getHeight(), null);
                } finally {
                    graphics.dispose();
                    decoded.flush();
                }
                try (var output = new ByteArrayOutputStream()) {
                    if (!ImageIO.write(icon, "png", output)) {
                        return "";
                    }
                    return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray());
                } finally {
                    icon.flush();
                }
            } finally {
                reader.dispose();
            }
        }
    }

    private static boolean hasImageSignature(byte[] bytes) {
        if (bytes.length < 8) {
            return false;
        }
        return (bytes[0] == (byte) 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && bytes[4] == 13 && bytes[5] == 10 && bytes[6] == 26 && bytes[7] == 10)
                || (bytes[0] == (byte) 0xff && bytes[1] == (byte) 0xd8 && bytes[2] == (byte) 0xff)
                || (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == '8'
                && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a')
                || (bytes[0] == 'B' && bytes[1] == 'M');
    }
}
