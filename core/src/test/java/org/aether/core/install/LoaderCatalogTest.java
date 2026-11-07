package org.aether.core.install;

import org.aether.proto.v1.LoaderCategory;
import org.aether.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 加载器收录表的测试。 */
class LoaderCatalogTest {

    @Test
    void containsAllRequestedLoaders() {
        Set<String> ids = LoaderCatalog.all().stream()
                .map(LoaderCatalog.Descriptor::id)
                .collect(Collectors.toSet());

        // 用户明确要求的收录范围
        for (String expected : new String[]{
                "vanilla", "fabric", "forge", "neoforge", "quilt",
                "liteloader", "optifine", "forbric", "morrow"}) {
            assertTrue(ids.contains(expected), "应收录加载器：" + expected + "，实际=" + ids);
        }
    }

    @Test
    void forbricIsCrossLoader() {
        LoaderCatalog.Descriptor forbric = LoaderCatalog.byId("forbric");
        assertNotNull(forbric);
        assertEquals(LoaderKind.LOADER_KIND_FORBRIC, forbric.kind());
        assertEquals(LoaderCategory.LOADER_CATEGORY_CROSS_LOADER, forbric.category(),
                "Forbric 是跨加载器兼容层");
        assertTrue(forbric.officialUrl().contains("Forbric-mod-loader"));
        // 必须把已知坑讲出来，否则用户会以为是安装错误
        assertTrue(forbric.caveats().stream().anyMatch(c -> c.contains("Sodium")),
                "应记录 NeoForge 版 Sodium 的已知崩溃：" + forbric.caveats());
    }

    @Test
    void morrowIsNative() {
        LoaderCatalog.Descriptor morrow = LoaderCatalog.byId("morrow");
        assertNotNull(morrow);
        assertEquals(LoaderKind.LOADER_KIND_MORROW, morrow.kind());
        assertEquals(LoaderCategory.LOADER_CATEGORY_NATIVE, morrow.category());
        assertTrue(morrow.installNotes().contains("Rust"), morrow.installNotes());
        assertTrue(morrow.caveats().stream().anyMatch(c -> c.contains("JDK 21")),
                "应记录 JDK 21+ 的要求：" + morrow.caveats());
        assertTrue(morrow.caveats().stream().anyMatch(c -> c.contains("enable-native-access")),
                "应记录 Panama 的授权要求");
    }

    @Test
    void optifineIsOfferedAsModNotAsInstalledLoader() {
        LoaderCatalog.Descriptor optifine = LoaderCatalog.byId("optifine");
        assertNotNull(optifine);
        // 决策变更（2026-11）：OptiFine 不再作为加载器安装，改为按普通 mod 使用
        assertEquals(LoaderCategory.LOADER_CATEGORY_CROSS_LOADER, optifine.category());
        assertFalse(optifine.implemented(), "不代下、不代装：官方禁止第三方直链");
        assertTrue(optifine.caveats().stream().anyMatch(c -> c.contains("版权")),
                "OptiFine 因版权不能直链，必须提示用户手动放置");
        assertTrue(optifine.installNotes().contains("mods/"),
                "要告诉用户 Forge 下直接放进 mods/：" + optifine.installNotes());
        assertTrue(optifine.installNotes().contains("OptiFabric"),
                "Fabric 需要 OptiFabric，说明里必须写");
    }

    @Test
    void lookupsWork() {
        assertNull(LoaderCatalog.byId("不存在"));
        assertNull(LoaderCatalog.byId(null));
        assertNull(LoaderCatalog.byKind(LoaderKind.LOADER_KIND_UNSPECIFIED));

        assertEquals("fabric", LoaderCatalog.byId("FABRIC").id(), "查找应忽略大小写");
        assertEquals("forge", LoaderCatalog.byKind(LoaderKind.LOADER_KIND_FORGE).id());
    }

    @Test
    void implementedSetMatchesReality() {
        Set<String> implemented = LoaderCatalog.implemented().stream()
                .map(LoaderCatalog.Descriptor::id)
                .collect(Collectors.toSet());
        // 元数据型加载器（原版 + Fabric + Quilt）有完整自动安装链路
        assertTrue(implemented.contains("vanilla"));
        assertTrue(implemented.contains("fabric"));
        assertTrue(implemented.contains("quilt"), "Quilt 与 Fabric 同构，已接入");
        assertTrue(implemented.contains("forge"), "Forge 走官方 installer，已接入");
        assertTrue(implemented.contains("neoforge"), "NeoForge 与 Forge 同一条路径，已接入");
        assertTrue(!implemented.contains("forbric"), "Forbric 需官方安装器，尚未实现");
        assertTrue(!implemented.contains("morrow"), "Morrow 需 agent + .mor，尚未实现");
    }

    @Test
    void everyDescriptorIsComplete() {
        for (LoaderCatalog.Descriptor descriptor : LoaderCatalog.all()) {
            assertNotNull(descriptor.id());
            assertTrue(!descriptor.id().isBlank());
            assertTrue(!descriptor.displayName().isBlank(), descriptor.id() + " 缺展示名");
            assertTrue(!descriptor.installNotes().isBlank(), descriptor.id() + " 缺安装说明");
            assertEquals(descriptor.id().toLowerCase(), descriptor.id(),
                    "短标识应为小写，规则文件与前端都依赖它：" + descriptor.id());
        }
    }
}
