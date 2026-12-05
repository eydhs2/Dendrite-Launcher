package org.dendrite.core.content;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 真实网络冒烟：CurseForge 整合包导入的核心一步——**按 projectID + fileID 回查文件**。
 *
 * <p>离线测试只能覆盖 manifest 解析；这一步必须打真实接口，才能证明
 * "manifest 里只有两个数字 ID 也能拿到可下载地址"。
 * 默认跳过，手动运行：
 * <pre>
 * $env:DENDRITE_SMOKE="true"
 * $env:DENDRITE_HTTP_PROXY="http://127.0.0.1:7897"   # 需要代理时
 * ./gradlew.bat :core:test --tests "*CurseForgeFileLookupSmokeTest*"
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "DENDRITE_SMOKE", matches = "true")
class CurseForgeFileLookupSmokeTest {

    /** 任取一组公开的 projectID + fileID：只要接口能回查，就说明 manifest 那种"只有两个数字 ID"的形态可用。 */
    private static final String PROJECT_ID = "238222";
    private static final String FILE_ID = "4801234";

    @Test
    void resolvesFileByIdWithoutApiKey() {
        var client = new CurseForgeClient("");
        System.out.println("[0] 后端：" + client.backendDescription());
        var file = client.file(PROJECT_ID, FILE_ID);
        System.out.println("[1] 文件名：" + file.fileName());
        System.out.println("[2] 下载地址：" + file.url());
        System.out.println("[3] SHA1：" + file.sha1() + " 大小：" + file.size());
        assertFalse(file.fileName().isBlank(), "必须能拿到文件名");
        assertTrue(file.url().startsWith("http"), "必须能拿到可下载地址：" + file.url());
        assertTrue(file.size() > 0, "必须能拿到文件大小");
    }
}
