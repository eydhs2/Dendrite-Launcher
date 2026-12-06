package org.dendrite.core.install;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Forge 完整构建清单解析（maven-metadata.xml）。
 *
 * <p>历史行为是只列 promotions 的 recommended/latest 两个点，用户看到的是
 * "Forge 只有 2 个版本"；这里改为从 maven 的完整版本索引里按 MC 前缀筛选，
 * 与官方 installer 实际可安装的构建一一对应。
 */
class ForgeVersionsTest {

    private static final String METADATA = """
            <?xml version="1.0" encoding="UTF-8"?>
            <metadata>
              <groupId>net.minecraftforge</groupId>
              <artifactId>forge</artifactId>
              <versioning>
                <latest>1.21.9-26.1.0.3</latest>
                <release>1.21.9-26.1.0.3</release>
                <versions>
                  <version>1.20.1-47.2.0</version>
                  <version>1.20.1-47.4.0</version>
                  <version>1.20.1-47.4.28</version>
                  <version>1.21.1-52.0.1</version>
                  <version>1.20.1-47.4.28</version>
                </versions>
                <lastUpdated>20261101000000</lastUpdated>
              </versioning>
            </metadata>
            """;

    @Test
    void extractsEveryBuildOfRequestedMinecraftVersion() throws IOException {
        List<String> builds = ForgeInstaller.parseForgeVersionsXml(METADATA, "1.20.1");
        assertEquals(List.of("47.2.0", "47.4.0", "47.4.28"), builds,
                "只保留该 MC 的构建号，并按元数据顺序去重");
    }

    @Test
    void noBuildsMeansFailureSoCallerCanFallBackToPromotions() {
        assertThrows(IOException.class,
                () -> ForgeInstaller.parseForgeVersionsXml(METADATA, "1.7.10"),
                "拿不到该版本的构建时要抛错，而不是静默返回空列表");
    }

    @Test
    void blankOrBrokenMetadataIsRejected() {
        assertThrows(IOException.class, () -> ForgeInstaller.parseForgeVersionsXml("", "1.20.1"));
        assertThrows(IOException.class, () -> ForgeInstaller.parseForgeVersionsXml(
                "<metadata><version>1.20.1</version></metadata>", "1.20.1"));
        assertTrue(METADATA.contains("1.20.1-47.4.0"));
    }
}
