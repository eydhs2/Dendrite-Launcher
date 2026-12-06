package org.dendrite.core.instance;

import java.nio.file.Path;

/**
 * 一个「识别问题」：磁盘上有东西，但按契约不能变成一个可玩条目（或能玩但有缺陷）。
 *
 * <p>设计原则：**失败必须可查**。旧实现遇到坏 JSON 只是跳过并写日志，
 * 用户在界面上只会看到「版本列表少了一个」而不知道原因；这里把路径、清单、原因全部带回协议。
 *
 * @param directory     出问题的版本目录
 * @param directoryId   目录名（非法 ID 时是原始目录名；Classic 相关为空）
 * @param manifestPath  涉及的清单（已定位到某个 json 时非空）
 * @param kind          问题分类（UI 按它本地化）
 * @param message       面向用户的中文说明
 * @param detail        技术细节（异常消息），可能为空
 * @param blocking      true = 该目录不会出现在实例列表；false = 仍可玩，只是有缺陷提示
 */
public record InstanceScanIssue(
        Path directory,
        String directoryId,
        Path manifestPath,
        Kind kind,
        String message,
        String detail,
        boolean blocking) {

    /** 与协议 {@code InstanceScanProblemKind} 一一对应（映射在 gRPC 层）。 */
    public enum Kind {
        INVALID_ID,
        EMPTY_DIRECTORY,
        NO_MANIFEST,
        MALFORMED_MANIFEST,
        MISSING_PRIMARY_JAR,
        MISSING_PARENT,
        PARENT_CYCLE,
        NESTED_VERSION,
        IO_ERROR
    }

    public InstanceScanIssue {
        directoryId = directoryId == null ? "" : directoryId;
        message = message == null ? "" : message;
        detail = detail == null ? "" : detail;
        kind = kind == null ? Kind.IO_ERROR : kind;
    }

    /** 便捷构造：阻断性问题（目录不会进列表）。 */
    public static InstanceScanIssue blocking(Path directory, String directoryId, Path manifestPath,
                                             Kind kind, String message, String detail) {
        return new InstanceScanIssue(directory, directoryId, manifestPath, kind, message, detail, true);
    }

    /** 便捷构造：非阻断问题（条目仍可用）。 */
    public static InstanceScanIssue warning(Path directory, String directoryId, Path manifestPath,
                                            Kind kind, String message, String detail) {
        return new InstanceScanIssue(directory, directoryId, manifestPath, kind, message, detail, false);
    }
}
