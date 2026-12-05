package org.dendrite.core.instance;

import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class InstanceIconResolverTest {
    @TempDir Path root;

    @Test
    void explicitIconWinsAndKeepsAspectRatio() throws Exception {
        Path custom = root.resolve("custom.data");
        Files.write(custom, image("png", Color.RED, 512, 256));
        Files.write(root.resolve("icon.png"), image("png", Color.BLUE, 16, 16));

        var icon = InstanceIconResolver.resolveIcon(custom.toString(), root, LoaderKind.LOADER_KIND_FABRIC,
                key -> { throw new AssertionError("有效自定义图标不应读取默认素材"); });
        BufferedImage png = decode(icon.dataUrl());
        assertEquals(128, png.getWidth());
        assertEquals(64, png.getHeight());
        assertEquals(Color.RED.getRGB(), png.getRGB(0, 0));
        assertEquals("fabric", icon.defaultKey());
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpg", "jpeg", "bmp", "gif"})
    void discoversEveryVersionIconFormatAndReturnsPng(String format) throws Exception {
        Files.write(root.resolve("icon." + format), image(format, Color.BLUE, 16, 16));
        var icon = InstanceIconResolver.resolveIcon("", root, LoaderKind.LOADER_KIND_VANILLA,
                key -> null);
        Color pixel = new Color(decode(icon.dataUrl()).getRGB(0, 0));
        assertTrue(pixel.getRed() <= 2 && pixel.getGreen() <= 2 && pixel.getBlue() >= 253,
                "JPEG 压缩允许微小色差，其余格式应保留蓝色");
    }

    @Test
    void invalidExplicitPathAndCorruptFirstCandidateFallThrough() throws Exception {
        Files.writeString(root.resolve("icon.png"), "不是 PNG");
        Files.write(root.resolve("icon.jpg"), image("jpg", Color.GREEN, 16, 16));
        var icon = InstanceIconResolver.resolveIcon("\u0000", root, null, key -> null);
        assertNotNull(decode(icon.dataUrl()));
        assertEquals("grass", icon.defaultKey());
    }

    @Test
    void pngWinsOverOtherVersionCandidates() throws Exception {
        Files.write(root.resolve("icon.png"), image("png", Color.RED, 16, 16));
        Files.write(root.resolve("icon.gif"), image("gif", Color.BLUE, 16, 16));
        var icon = InstanceIconResolver.resolveIcon(null, root, null, key -> null);
        assertEquals(Color.RED.getRGB(), decode(icon.dataUrl()).getRGB(0, 0));
    }

    @Test
    void badSignatureAndDecodeFailureUseDefault() throws Exception {
        byte[] fallback = image("png", Color.GREEN, 16, 16);
        Path custom = root.resolve("bad.png");
        for (byte[] invalid : List.of("<svg xmlns='x'/>".getBytes(java.nio.charset.StandardCharsets.UTF_8),
                Arrays.copyOf(image("png", Color.RED, 16, 16), 8))) {
            Files.write(custom, invalid);
            var icon = InstanceIconResolver.resolveIcon(custom.toString(), root, LoaderKind.LOADER_KIND_FORGE,
                    key -> new ByteArrayInputStream(fallback));
            assertEquals(Color.GREEN.getRGB(), decode(icon.dataUrl()).getRGB(0, 0));
        }
    }

    @Test
    void oversizedFileFallsBackEvenWhenItStartsWithValidPng() throws Exception {
        Path custom = root.resolve("huge.png");
        Files.write(custom, Arrays.copyOf(image("png", Color.RED, 16, 16),
                InstanceIconResolver.MAX_FILE_BYTES + 1));
        Files.write(root.resolve("icon.png"), image("png", Color.BLUE, 16, 16));
        var icon = InstanceIconResolver.resolveIcon(custom.toString(), root, null, key -> null);
        assertEquals(Color.BLUE.getRGB(), decode(icon.dataUrl()).getRGB(0, 0));
    }

    @Test
    void exactFileLimitIsAllowed() throws Exception {
        Path custom = root.resolve("limit.png");
        Files.write(custom, Arrays.copyOf(image("png", Color.RED, 16, 16),
                InstanceIconResolver.MAX_FILE_BYTES));
        var icon = InstanceIconResolver.resolveIcon(custom.toString(), root, null, key -> null);
        assertEquals(Color.RED.getRGB(), decode(icon.dataUrl()).getRGB(0, 0));
    }

    @Test
    void oversizedDimensionsAreRejectedFromHeaderBeforeDecode() throws Exception {
        byte[] fallback = image("png", Color.GREEN, 16, 16);
        for (boolean wide : List.of(true, false)) {
            int tooLarge = InstanceIconResolver.MAX_DIMENSION + 1;
            byte[] oversized = image("png", Color.RED, wide ? tooLarge : 16, wide ? 16 : tooLarge);
            Path custom = root.resolve("dimensions.png");
            Files.write(custom, oversized);
            var icon = InstanceIconResolver.resolveIcon(custom.toString(), root, null,
                    key -> new ByteArrayInputStream(fallback));
            assertEquals(Color.GREEN.getRGB(), decode(icon.dataUrl()).getRGB(0, 0));
        }
    }

    @Test
    void maximumDimensionIsAllowedAndSubsampled() throws Exception {
        Path custom = root.resolve("wide.png");
        Files.write(custom, image("png", Color.RED, InstanceIconResolver.MAX_DIMENSION, 32));
        var icon = InstanceIconResolver.resolveIcon(custom.toString(), root, null, key -> null);
        assertEquals(128, decode(icon.dataUrl()).getWidth());
        assertEquals(1, decode(icon.dataUrl()).getHeight());
    }

    @Test
    void loaderDefaultFallsBackToGrassAndMissingResourcesStayNonFatal() throws Exception {
        byte[] grass = image("png", Color.GREEN, 16, 16);
        List<String> requested = new ArrayList<>();
        var icon = InstanceIconResolver.resolveIcon("", root, LoaderKind.LOADER_KIND_FORGE, key -> {
            requested.add(key);
            return key.equals("grass") ? new ByteArrayInputStream(grass) : null;
        });
        assertEquals(List.of("forge", "grass"), requested);
        assertEquals(Color.GREEN.getRGB(), decode(icon.dataUrl()).getRGB(0, 0));
        assertEquals("forge", icon.defaultKey());
        assertEquals("", InstanceIconResolver.resolveIcon("", root, LoaderKind.LOADER_KIND_FORGE,
                key -> null).dataUrl());
        assertEquals("", InstanceIconResolver.resolveIcon("", root, LoaderKind.LOADER_KIND_FORGE,
                key -> { throw new IllegalStateException("素材读取失败"); }).dataUrl());
    }

    @Test
    void resourceStreamIsBoundedBeforeAnyDecode() {
        AtomicInteger bytesRead = new AtomicInteger();
        var icon = InstanceIconResolver.resolveIcon("", root, null, key -> new InputStream() {
            @Override public int read() {
                bytesRead.incrementAndGet();
                return 0;
            }
        });
        assertEquals(InstanceIconResolver.MAX_FILE_BYTES + 1, bytesRead.get());
        assertEquals("", icon.dataUrl());
    }

    @Test
    void knownLoadersSelectTheirOwnDefaultAndUnknownSelectsGrass() throws Exception {
        byte[] fallback = image("png", Color.GREEN, 16, 16);
        for (var loader : LoaderKind.values()) {
            List<String> requested = new ArrayList<>();
            var icon = InstanceIconResolver.resolveIcon("", root, loader, key -> {
                requested.add(key);
                return new ByteArrayInputStream(fallback);
            });
            assertEquals(List.of(InstanceIconResolver.defaultIconKey(loader)), requested);
            assertNotNull(decode(icon.dataUrl()));
        }
        assertEquals("fabric", InstanceIconResolver.defaultIconKey(LoaderKind.LOADER_KIND_FABRIC));
        assertEquals("forge", InstanceIconResolver.defaultIconKey(LoaderKind.LOADER_KIND_FORGE));
        assertEquals("neoforge", InstanceIconResolver.defaultIconKey(LoaderKind.LOADER_KIND_NEOFORGE));
        assertEquals("quilt", InstanceIconResolver.defaultIconKey(LoaderKind.LOADER_KIND_QUILT));
        assertEquals("optifine", InstanceIconResolver.defaultIconKey(LoaderKind.LOADER_KIND_OPTIFINE));
        assertEquals("legacyfabric", InstanceIconResolver.defaultIconKey(LoaderKind.LOADER_KIND_LEGACY_FABRIC));
        assertEquals("cleanroom", InstanceIconResolver.defaultIconKey(LoaderKind.LOADER_KIND_CLEANROOM));
        assertEquals("grass", InstanceIconResolver.defaultIconKey(LoaderKind.LOADER_KIND_VANILLA));
        assertEquals("grass", InstanceIconResolver.defaultIconKey(LoaderKind.UNRECOGNIZED));
    }

    @Test
    void bundledDefaultsReallyProducePngBase64() throws Exception {
        for (var loader : List.of(LoaderKind.LOADER_KIND_VANILLA, LoaderKind.LOADER_KIND_FORGE,
                LoaderKind.LOADER_KIND_FABRIC, LoaderKind.LOADER_KIND_NEOFORGE, LoaderKind.LOADER_KIND_QUILT,
                LoaderKind.LOADER_KIND_OPTIFINE, LoaderKind.LOADER_KIND_LEGACY_FABRIC,
                LoaderKind.LOADER_KIND_CLEANROOM)) {
            String key = InstanceIconResolver.defaultIconKey(loader);
            try (var resource = InstanceIconResolver.class.getResourceAsStream(
                    "/assets/instance-icons/" + key + ".png")) {
                assertNotNull(resource, "缺少默认图标素材：" + key);
            }
            BufferedImage png = decode(InstanceIconResolver.resolveIcon("", root, loader).dataUrl());
            assertTrue(png.getWidth() <= 128 && png.getHeight() <= 128);
        }
    }

    private static byte[] image(String format, Color color, int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        var graphics = image.createGraphics();
        try {
            graphics.setColor(color);
            graphics.fillRect(0, 0, width, height);
        } finally {
            graphics.dispose();
        }
        try (var output = new ByteArrayOutputStream()) {
            assertTrue(ImageIO.write(image, format, output));
            return output.toByteArray();
        }
    }

    private static BufferedImage decode(String dataUrl) throws Exception {
        assertTrue(dataUrl.startsWith("data:image/png;base64,"), "必须返回 PNG data URL");
        byte[] png = Base64.getDecoder().decode(dataUrl.substring("data:image/png;base64,".length()));
        assertEquals((byte) 0x89, png[0]);
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(png));
        assertNotNull(decoded);
        return decoded;
    }
}
