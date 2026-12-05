package org.dendrite.core.install;

import org.dendrite.proto.v1.LoaderCategory;
import org.dendrite.proto.v1.LoaderKind;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 加载器收录表的测试。 */
class LoaderCatalogTest {

    /** 2026-11 收口后真正能一键安装的 9 个加载器。 */
    private static final Set<String> IMPLEMENTED = new LinkedHashSet<>(List.of(
            "vanilla", "fabric", "quilt", "legacyfabric", "forge", "neoforge",
            "liteloader", "cleanroom", "forbric"));

    @Test
    void containsAllRequestedLoaders() {
        Set<String> ids = LoaderCatalog.all().stream()
                .map(LoaderCatalog.Descriptor::id)
                .collect(Collectors.toSet());

        // 用户明确要求的收录范围
        for (String expected : new String[]{
                "vanilla", "fabric", "forge", "neoforge", "quilt", "legacyfabric",
                "liteloader", "optifine", "forbric", "morrow", "cleanroom"}) {
            assertTrue(ids.contains(expected), "应收录加载器：" + expected + "，实际=" + ids);
        }
        assertEquals(11, ids.size(), "协议里收录的加载器数量：" + ids);
    }

    @Test
    void forbiddenIsCrossLoader() {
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
    void morrowIsNativeAndHonestlyNotImplemented() {
        LoaderCatalog.Descriptor morrow = LoaderCatalog.byId("morrow");
        assertNotNull(morrow);
        assertEquals(LoaderKind.LOADER_KIND_MORROW, morrow.kind());
        assertEquals(LoaderCategory.LOADER_CATEGORY_NATIVE, morrow.category());
        assertTrue(morrow.installNotes().contains("Rust"), morrow.installNotes());
        assertTrue(morrow.caveats().stream().anyMatch(c -> c.contains("JDK 21")),
                "应记录 JDK 21+ 的要求：" + morrow.caveats());
        assertTrue(morrow.caveats().stream().anyMatch(c -> c.contains("enable-native-access")),
                "应记录 Panama 的授权要求");
        // 2026-11 实测：发行物里只有 linux 的原生库，Windows 上装不起来 → 不自动安装
        assertFalse(morrow.implemented(), "没有 Windows natives，自动安装只会得到一个装完就崩的实例");
        assertTrue(morrow.caveats().stream().anyMatch(c -> c.contains("morrow_runtime.dll")),
                "必须把「缺 Windows 原生库」这个事实写出来：" + morrow.caveats());
        assertTrue(morrow.caveats().stream().anyMatch(c -> c.contains("cargo build")),
                "要给出可操作的自建方式：" + morrow.caveats());
        assertTrue(morrow.caveats().stream().anyMatch(c -> c.contains("-javaagent")),
                "手动步骤里要有 -javaagent：" + morrow.caveats());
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
        // caveats 要能当"用户该怎么做"来读
        assertTrue(optifine.installNotes().contains("optifine.net"),
                "要告诉用户去哪儿手动下：" + optifine.installNotes());
        assertTrue(optifine.caveats().stream().anyMatch(c -> c.contains("OptiFabric")),
                "caveats 里也要写明 Fabric 实例的额外依赖：" + optifine.caveats());
        assertTrue(optifine.caveats().stream().anyMatch(c -> c.contains("Sodium")),
                "要提示与 Sodium/Iris 等优化模组冲突：" + optifine.caveats());
    }

    @Test
    void legacyFabricIsImplementedAgainstItsOwnMeta() {
        LoaderCatalog.Descriptor legacy = LoaderCatalog.byId("legacyfabric");
        assertNotNull(legacy);
        assertEquals(LoaderKind.LOADER_KIND_LEGACY_FABRIC, legacy.kind());
        assertTrue(legacy.implemented(), "meta.legacyfabric.net 与 Fabric 同构，已接入");
        assertTrue(legacy.installNotes().contains("meta.legacyfabric.net"),
                legacy.installNotes());
        assertTrue(legacy.caveats().stream().anyMatch(c -> c.contains("1.13.2")),
                "要说明只覆盖老版本：" + legacy.caveats());
        assertTrue(legacy.caveats().stream().anyMatch(c -> c.contains("legacyfabric-")),
                "要说明版本目录名的命名空间：" + legacy.caveats());
    }

    @Test
    void cleanroomIsImplementedThroughItsOfficialInstaller() {
        LoaderCatalog.Descriptor cleanroom = LoaderCatalog.byId("cleanroom");
        assertNotNull(cleanroom);
        assertEquals(LoaderKind.LOADER_KIND_CLEANROOM, cleanroom.kind());
        assertTrue(cleanroom.implemented(), "官方有 installer jar，走无头 client 模式");
        assertEquals(LoaderCategory.LOADER_CATEGORY_EXTERNAL_INSTALLER, cleanroom.category(),
                "Cleanroom 的安装方式是跑官方 installer");
        assertTrue(cleanroom.installNotes().contains("installer.jar"), cleanroom.installNotes());
        assertTrue(cleanroom.caveats().stream().anyMatch(c -> c.contains("1.12.2")),
                "只支持 1.12.2 这个事实必须写出来：" + cleanroom.caveats());
        assertTrue(cleanroom.caveats().stream().anyMatch(c -> c.contains("Java 25")),
                "运行时要求 Java 25，必须写出来：" + cleanroom.caveats());
    }

    @Test
    void liteloaderIsInstallableAgainButOnlyWithVerifiedBytes() {
        LoaderCatalog.Descriptor liteloader = LoaderCatalog.byId("liteloader");
        assertNotNull(liteloader);
        assertTrue(liteloader.implemented(),
                "2026-11 复核实测：dl.liteloader.com/versions/ 的 jar 与官方清单 md5 一致");
        assertTrue(liteloader.caveats().stream().anyMatch(c -> c.contains("md5")),
                "校验口径要写清楚：" + liteloader.caveats());
        assertTrue(liteloader.caveats().stream().anyMatch(c -> c.contains("repo.mumfrey.com")),
                "镜像现状要写清楚：" + liteloader.caveats());
        assertTrue(liteloader.caveats().stream().anyMatch(c -> c.contains("1.8.9")),
                "校验对不上的版本也要点名：" + liteloader.caveats());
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
        assertEquals(IMPLEMENTED, implemented,
                "implemented 必须与真实安装能力一致：morrow（缺 Windows 原生库）与 optifine（版权）只有手动步骤");

        assertTrue(implemented.contains("legacyfabric"), "Legacy Fabric 走 meta，已接入");
        assertTrue(implemented.contains("cleanroom"), "Cleanroom 走官方 installer，已接入");
        assertTrue(implemented.contains("forbric"), "Forbric 走官方 installer，已接入");
        assertTrue(implemented.contains("liteloader"), "LiteLoader 镜像恢复可校验，已接入");
        assertFalse(implemented.contains("morrow"));
        assertFalse(implemented.contains("optifine"));
    }

    @Test
    void everyUnimplementedLoaderExplainsItself() {
        for (LoaderCatalog.Descriptor descriptor : LoaderCatalog.all()) {
            if (descriptor.implemented()) {
                assertTrue(descriptor.installNotes().length() > 20,
                        descriptor.id() + " 已实现却没说清怎么装");
                continue;
            }
            assertFalse(descriptor.caveats().isEmpty(),
                    descriptor.id() + " 不能自动安装，却没有给出任何原因/手动步骤");
            int explained = descriptor.caveats().stream()
                    .mapToInt(String::length).sum();
            assertTrue(explained > 100,
                    descriptor.id() + " 的说明太短，不足以让用户判断怎么办：" + descriptor.caveats());
        }
    }

    @Test
    void everyDescriptorIsComplete() {
        for (LoaderCatalog.Descriptor descriptor : LoaderCatalog.all()) {
            assertNotNull(descriptor.id());
            assertTrue(!descriptor.id().isBlank());
            assertTrue(!descriptor.displayName().isBlank(), descriptor.id() + " 缺展示名");
            assertTrue(!descriptor.installNotes().isBlank(), descriptor.id() + " 缺安装说明");
            assertTrue(descriptor.officialUrl().startsWith("http"),
                    descriptor.id() + " 的官方地址不像 URL：" + descriptor.officialUrl());
            assertEquals(descriptor.id().toLowerCase(), descriptor.id(),
                    "短标识应为小写，规则文件与前端都依赖它：" + descriptor.id());
        }
    }
}
