package org.dendrite.core.download;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 镜像规则语义测试。规则表与 HMCL 对齐，语义必须严格保持：
 * 前缀替换、首个匹配优先、fallbackOnly 规则永不优先。
 */
class MirrorRulesTest {

    private final MirrorRules rules = MirrorRules.bmclApi();

    @Test
    void prefersMirrorByDefault() {
        List<String> candidates = rules.resolve(
                "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json",
                MirrorRules.Mode.PREFER_MIRROR);

        assertEquals(2, candidates.size());
        assertEquals(MirrorRules.BMCLAPI_ROOT + "/mc/game/version_manifest_v2.json", candidates.get(0));
        assertEquals("https://piston-meta.mojang.com/mc/game/version_manifest_v2.json", candidates.get(1));
    }

    @Test
    void officialOnlyProducesSingleCandidate() {
        List<String> candidates = rules.resolve(
                "https://launchermeta.mojang.com/x.json", MirrorRules.Mode.OFFICIAL_ONLY);
        assertEquals(List.of("https://launchermeta.mojang.com/x.json"), candidates);
    }

    @Test
    void preferOfficialPutsOfficialFirst() {
        List<String> candidates = rules.resolve(
                "https://launchermeta.mojang.com/x.json", MirrorRules.Mode.PREFER_OFFICIAL);
        assertEquals("https://launchermeta.mojang.com/x.json", candidates.get(0));
        assertTrue(candidates.get(1).startsWith(MirrorRules.BMCLAPI_ROOT));
    }

    @Test
    void appendsPathSuffixForMavenRepositories() {
        // libraries.minecraft.net 需要额外补 /libraries
        List<String> libs = rules.resolve(
                "https://libraries.minecraft.net/com/example/a/1.0/a-1.0.jar",
                MirrorRules.Mode.PREFER_MIRROR);
        assertEquals(MirrorRules.BMCLAPI_ROOT + "/libraries/com/example/a/1.0/a-1.0.jar", libs.get(0));

        // NeoForge 的 releases/ 前缀要替换为 /maven/
        List<String> neo = rules.resolve(
                "https://maven.neoforged.net/releases/net/neoforged/forge/1.0/forge-1.0.jar",
                MirrorRules.Mode.PREFER_MIRROR);
        assertEquals(MirrorRules.BMCLAPI_ROOT + "/maven/net/neoforged/forge/1.0/forge-1.0.jar", neo.get(0));

        // Fabric 元数据走 /fabric-meta
        List<String> fabric = rules.resolve(
                "https://meta.fabricmc.net/v2/versions/loader/1.20.1",
                MirrorRules.Mode.PREFER_MIRROR);
        assertEquals(MirrorRules.BMCLAPI_ROOT + "/fabric-meta/v2/versions/loader/1.20.1", fabric.get(0));
    }

    @Test
    void fallbackOnlyRulesNeverWinFirst() {
        // Modrinth 镜像内容可能滞后官方，因此即便选 PREFER_MIRROR 也必须官方优先
        List<String> candidates = rules.resolve(
                "https://api.modrinth.com/v2/project/sodium", MirrorRules.Mode.PREFER_MIRROR);

        assertEquals(2, candidates.size());
        assertEquals("https://api.modrinth.com/v2/project/sodium", candidates.get(0),
                "fallbackOnly 的镜像绝不能排在官方之前");
        assertTrue(candidates.get(1).startsWith("https://mod.mcimirror.top/modrinth"));
    }

    @Test
    void unknownUrlIsReturnedUnchanged() {
        List<String> candidates = rules.resolve(
                "https://example.com/some/file.jar", MirrorRules.Mode.PREFER_MIRROR);
        assertEquals(List.of("https://example.com/some/file.jar"), candidates);
    }

    @Test
    void assetObjectUrlsUseTwoCharPrefix() {
        String hash = "abcdef0123456789abcdef0123456789abcdef01";
        List<String> urls = MirrorRules.assetObjectUrls(MirrorRules.BMCLAPI_ROOT, hash);

        assertEquals(MirrorRules.BMCLAPI_ROOT + "/assets/ab/" + hash, urls.get(0));
        assertEquals("https://resources.download.minecraft.net/ab/" + hash, urls.get(1));
    }

    @Test
    void firstMatchingRuleWins() {
        // bmclapi 自身地址也必须被重写（防止用户配置了旧镜像域名）
        List<String> candidates = rules.resolve(
                "https://bmclapi2.bangbang93.com/versions/1.20.1/1.20.1.json",
                MirrorRules.Mode.PREFER_MIRROR);
        assertEquals(MirrorRules.BMCLAPI_ROOT + "/versions/1.20.1/1.20.1.json", candidates.get(0));
    }
}
