package org.dendrite.core.instance;

import org.dendrite.proto.v1.LoaderKind;

import java.nio.file.Path;

/**
 * 磁盘扫描出来的一个「可玩条目」——即 HMCL 语义下 {@code versions/<id>} 的每个目录。
 *
 * <p>它是**只读**的扫描结果，不代表用户配置；用户叠加层（显示名/图标/隔离/Java/内存/参数）
 * 由 {@link InstanceStore} 里的 {@link Instance} 提供，二者按 {@code id} 关联。
 *
 * @param id                    版本目录名（= 版本 ID，稳定身份）
 * @param gameVersion           原版游戏版本号（沿 inheritsFrom 链推出；可能为空）
 * @param loader                识别出的加载器
 * @param loaderVersion         加载器版本（可能为空：识别不出时只显示加载器名）
 * @param mainClass             清单里的主类（诊断用）
 * @param directory             版本目录绝对路径
 * @param manifestPath          实际使用的清单路径；Classic 布局为空
 * @param manifestConventional  清单是否就是约定名 {@code <id>.json}
 * @param primaryJar            主 jar 路径（可能不存在）
 * @param hasPrimaryJar         主 jar 是否存在
 * @param hasOptifine           是否含 OptiFine 组件
 * @param classic               是否为 {@code bin/minecraft.jar} 的 Classic 老布局
 * @param lastModifiedMs        目录/清单/主 jar 的最近修改时间（epoch 毫秒）
 */
public record InstanceScanEntry(
        String id,
        String gameVersion,
        LoaderKind loader,
        String loaderVersion,
        String mainClass,
        Path directory,
        Path manifestPath,
        boolean manifestConventional,
        Path primaryJar,
        boolean hasPrimaryJar,
        boolean hasOptifine,
        boolean classic,
        long lastModifiedMs) {

    public InstanceScanEntry {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("扫描条目必须有版本 ID");
        }
        gameVersion = gameVersion == null ? "" : gameVersion;
        loader = loader == null ? LoaderKind.LOADER_KIND_VANILLA : loader;
        loaderVersion = loaderVersion == null ? "" : loaderVersion;
        mainClass = mainClass == null ? "" : mainClass;
        hasOptifine = hasOptifine || loader == LoaderKind.LOADER_KIND_OPTIFINE;
        if (lastModifiedMs < 0) {
            lastModifiedMs = 0;
        }
    }

    /** 默认显示名（叠加层可覆盖）：扫描条目直接显示版本目录名。 */
    public String defaultDisplayName() {
        return id;
    }

    /** 是否有可用的清单文件（Classic 布局没有清单）。 */
    public boolean hasManifest() {
        return manifestPath != null;
    }
}
