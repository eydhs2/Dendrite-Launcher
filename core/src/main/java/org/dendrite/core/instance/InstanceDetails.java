package org.dendrite.core.instance;

import org.dendrite.core.fs.GameDirectory;
import org.dendrite.proto.v1.LoaderKind;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 从磁盘上的版本配置推断实例的展示信息（游戏版本、加载器、模组数）。
 *
 * <p>这些信息不单独存进实例配置——**以版本 JSON 为唯一事实来源**，
 * 避免出现"实例说自己是 Fabric，实际装的是 Forge"这种不一致。
 *
 * <p>清单定位走 {@link VersionManifestLocator} 的回退规则（与扫描器/启动器同一套），
 * 加载器判定走 {@link InstanceLoaderDetector}（inherit 链 + libraries + mainClass 三重判定），
 * 因此「HMCL/PCL 装的、清单名不规范的版本」也能被正确识别。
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
        InstanceLoaderDetector.Detection detection = detect(game.versionsDir(), instance.versionId());
        return new Details(detection.gameVersion(), detection.loader(), detection.loaderVersion(),
                countMods(game, instance));
    }

    /** 只推断元数据（不统计 mods），供启动/内容等只需要加载器信息的调用方使用。 */
    public static InstanceLoaderDetector.Detection detect(Path versionsDir, String versionId) {
        try {
            VersionManifestLocator.Chain chain = VersionManifestLocator.chain(versionsDir, versionId);
            return InstanceLoaderDetector.detect(versionId, chain);
        } catch (VersionManifestLocator.LocateException e) {
            LOG.debug("读取版本配置失败，退回按版本 ID 推断：{}（{}）", versionId, e.getMessage());
            return InstanceLoaderDetector.detectFromVersionId(versionId);
        } catch (RuntimeException e) {
            LOG.debug("推断实例详情失败：{}（{}）", versionId, e.toString());
            return InstanceLoaderDetector.detectFromVersionId(versionId);
        }
    }

    /** 统计实例 mods 目录里的 jar 数量（隔离模式下在 versions/&lt;id&gt;/mods）。 */
    static int countMods(GameDirectory game, Instance instance) {
        return countMods(game, instance.versionId(), instance.isolation());
    }

    /** 按版本 ID + 隔离模式统计 mods（扫描条目还没有 {@link Instance} 时使用）。 */
    public static int countMods(GameDirectory game, String versionId,
                                GameDirectory.Isolation isolation) {
        Path mods = game.modsDir(versionId, isolation);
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
