package org.dendrite.core.legacy;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 旧式资源布局兼容层的离线回归。
 *
 * <p>用真实的 {@code pre-1.6} 索引形态（{@code map_to_resources: true} + 原始文件名 key）
 * 造数据，验证三件事：铺出来的路径对、重复执行幂等、非法 key 被挡。
 * 这条路径不做对的话，远古版本能启动但**没有声音与语言文件**，属于"看着能跑其实是残的"。
 */
class LegacyAssetsTest {

    private static final String PRE_16_INDEX = """
            {
              "map_to_resources": true,
              "objects": {
                "icons/icon_16x16.png": {"hash": "bdf48ef6b5dd0eee9e4397e46b2a2c6c2c3a1c1a", "size": 3665},
                "minecraft/sounds/ambient/cave/cave1.ogg": {"hash": "aabbccddeeff00112233445566778899aabbccdd", "size": 12345}
              }
            }
            """;

    private static final String VIRTUAL_INDEX = """
            {
              "virtual": true,
              "objects": {
                "lang/en_US.lang": {"hash": "0011223344556677889900aabbccddeeff001122", "size": 64}
              }
            }
            """;

    private JsonObject index(String json) {
        return JsonParser.parseString(json).getAsJsonObject();
    }

    private void seedObject(Path objectsDir, String hash) throws IOException {
        Path file = objectsDir.resolve(hash.substring(0, 2)).resolve(hash);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "object-" + hash, StandardCharsets.UTF_8);
    }

    @Test
    void detectsLegacyLayoutFlags() {
        assertTrue(LegacyAssets.isLegacyIndex(index(PRE_16_INDEX)));
        assertTrue(LegacyAssets.isLegacyIndex(index(VIRTUAL_INDEX)));
        assertTrue(LegacyAssets.mapsToResources(index(PRE_16_INDEX)));
        assertFalse(LegacyAssets.mapsToResources(index(VIRTUAL_INDEX)));

        String modern = """
                {"objects": {"minecraft/lang/en_us.json": {"hash": "1111111111111111111111111111111111111111", "size": 1}}}
                """;
        assertFalse(LegacyAssets.isLegacyIndex(index(modern)));
        assertFalse(LegacyAssets.isLegacyIndex(null));
    }

    @Test
    void materializesVirtualTreeAndResourcesCopy(@TempDir Path tmp) throws IOException {
        Path objectsDir = tmp.resolve("assets/objects");
        Path virtualRoot = LegacyAssets.virtualRoot(tmp.resolve("assets"), "pre-1.6");
        Path resourcesDir = tmp.resolve("resources");
        seedObject(objectsDir, "bdf48ef6b5dd0eee9e4397e46b2a2c6c2c3a1c1a");
        seedObject(objectsDir, "aabbccddeeff00112233445566778899aabbccdd");

        int handled = LegacyAssets.materialize(index(PRE_16_INDEX), objectsDir, virtualRoot, resourcesDir);
        assertEquals(2, handled);

        Path icon = virtualRoot.resolve("icons/icon_16x16.png");
        Path sound = virtualRoot.resolve("minecraft/sounds/ambient/cave/cave1.ogg");
        assertTrue(Files.isRegularFile(icon), "虚拟资源树必须按原始文件名铺开");
        assertTrue(Files.isRegularFile(sound), "子目录必须被保留");
        assertTrue(Files.isRegularFile(resourcesDir.resolve("icons/icon_16x16.png")),
                "map_to_resources 必须再复制一份到 resources/");

        // 幂等：第二次不应再复制（数量仍按"已可用对象"计）
        assertEquals(2, LegacyAssets.materialize(index(PRE_16_INDEX), objectsDir, virtualRoot, resourcesDir));
        assertEquals(2, Files.walk(virtualRoot).filter(Files::isRegularFile).count());
    }

    @Test
    void missingObjectsAreSkippedInsteadOfFabricated(@TempDir Path tmp) throws IOException {
        Path objectsDir = tmp.resolve("assets/objects");
        Path virtualRoot = LegacyAssets.virtualRoot(tmp.resolve("assets"), "pre-1.6");
        // 一个对象存在、一个不存在
        seedObject(objectsDir, "bdf48ef6b5dd0eee9e4397e46b2a2c6c2c3a1c1a");
        int handled = LegacyAssets.materialize(index(PRE_16_INDEX), objectsDir, virtualRoot,
                tmp.resolve("resources"));
        assertEquals(1, handled, "缺失的对象不能算作已铺开");
        assertFalse(Files.exists(virtualRoot.resolve("minecraft/sounds/ambient/cave/cave1.ogg")),
                "缺失对象不能生成空文件冒充资源");
    }

    @Test
    void launchAssetsDirOnlySwitchesWhenVirtualTreeExists(@TempDir Path tmp) throws IOException {
        Path assetsDir = tmp.resolve("assets");
        Path virtualRoot = LegacyAssets.virtualRoot(assetsDir, "pre-1.6");
        // 还没铺开时仍回退到 assets/，避免把不存在的目录传给游戏
        assertEquals(assetsDir, LegacyAssets.resolveLaunchAssetsDir(index(PRE_16_INDEX), "pre-1.6", assetsDir));
        Files.createDirectories(virtualRoot);
        assertEquals(virtualRoot, LegacyAssets.resolveLaunchAssetsDir(index(PRE_16_INDEX), "pre-1.6", assetsDir));
        // 现代索引永远用 assets/
        String modern = """
                {"objects": {}}
                """;
        assertEquals(assetsDir, LegacyAssets.resolveLaunchAssetsDir(index(modern), "1.21", assetsDir));
    }

    @Test
    void pathTraversalInIndexKeyIsRejected(@TempDir Path tmp) {
        assertThrows(IOException.class, () -> LegacyAssets.safeResolve(tmp, "../escape.png"));
        assertThrows(IOException.class, () -> LegacyAssets.safeResolve(tmp, "a/../../escape.png"));
        assertThrows(IOException.class, () -> LegacyAssets.safeResolve(tmp, "/abs/path.png"));
        assertThrows(IOException.class, () -> LegacyAssets.safeResolve(tmp, ""));
        // 正常的深层 key 必须通过
        try {
            assertEquals(tmp.resolve("minecraft/lang/en_us.lang").normalize(),
                    LegacyAssets.safeResolve(tmp, "minecraft/lang/en_US.lang").normalize());
        } catch (IOException e) {
            throw new AssertionError("合法 key 不应被拒绝", e);
        }
    }

    @Test
    void readIndexReturnsEmptyOnMissingFile(@TempDir Path tmp) {
        assertTrue(LegacyAssets.readIndex(tmp.resolve("absent.json")).isEmpty());
        assertTrue(LegacyAssets.readIndex(null).isEmpty());
    }
}
