package org.dendrite.core.install;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import java.util.stream.Collectors;

import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;

/**
 * 加载器目录测试。
 *
 * <p>2026-12 用户要求「把其他奇奇怪怪的模组加载器支持去掉」后，目录只保留主流 5 项：
 * 原版 / Fabric / Quilt / Forge / NeoForge。已裁剪项（Legacy Fabric / LiteLoader /
 * OptiFine / Cleanroom / Forbric / Morrow）的协议枚举仍在（已装版本可被
 * {@code InstanceLoaderDetector} 识别），但不再出现在安装选择器里。
 *
 * <p>裁剪决定由本测试钉死：谁把旧 Descriptor 加回目录，这里会红。
 */
class LoaderCatalogTest {

    @Test
    void catalogContainsOnlyMainstreamLoaders() {
        Set<String> ids = LoaderCatalog.all().stream()
                .map(LoaderCatalog.Descriptor::id)
                .collect(Collectors.toSet());
        assertEquals(Set.of("vanilla", "fabric", "quilt", "forge", "neoforge"), ids,
                "安装目录只应保留主流加载器，实际=" + ids);
        assertEquals(5, LoaderCatalog.all().size(), "收录数量：" + ids);
    }

    @Test
    void trimmedLoadersAreNotInstallable() {
        for (String trimmed : new String[]{
                "legacyfabric", "liteloader", "optifine", "cleanroom", "forbric", "morrow"}) {
            assertNull(LoaderCatalog.byId(trimmed),
                    "已裁剪的加载器不应出现在安装目录：" + trimmed);
        }
    }

    @Test
    void mainstreamLoadersAreImplemented() {
        for (String id : new String[]{"vanilla", "fabric", "forge", "neoforge", "quilt"}) {
            LoaderCatalog.Descriptor descriptor = LoaderCatalog.byId(id);
            assertNotNull(descriptor, "应收录加载器：" + id);
            assertTrue(descriptor.implemented(), id + " 应支持自动安装");
            assertNotNull(descriptor.officialUrl(), id + " 应有官方站点");
            assertTrue(descriptor.installNotes() != null && !descriptor.installNotes().isBlank(),
                    id + " 应有安装说明");
        }
    }

    @Test
    void kindsMatchProtocol() {
        assertEquals(LoaderKind.LOADER_KIND_VANILLA, LoaderCatalog.byId("vanilla").kind());
        assertEquals(LoaderKind.LOADER_KIND_FABRIC, LoaderCatalog.byId("fabric").kind());
        assertEquals(LoaderKind.LOADER_KIND_QUILT, LoaderCatalog.byId("quilt").kind());
        assertEquals(LoaderKind.LOADER_KIND_FORGE, LoaderCatalog.byId("forge").kind());
        assertEquals(LoaderKind.LOADER_KIND_NEOFORGE, LoaderCatalog.byId("neoforge").kind());
    }

    @Test
    void noTwoLoadersShareTheSameKind() {
        long distinct = LoaderCatalog.all().stream().map(LoaderCatalog.Descriptor::kind).distinct().count();
        assertEquals(LoaderCatalog.all().size(), distinct, "加载器 kind 不应重复");
    }
}
