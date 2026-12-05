package org.dendrite.core.content;

import org.dendrite.proto.v1.LoaderKind;

import java.util.List;

/**
 * 内容源统一抽象。
 *
 * <p>存在的理由：Modrinth 与 CurseForge 的**协议形状完全不同**（前者一个版本自带多个文件
 * 与 "required/optional" 依赖；后者一个文件就是下载单元，依赖只有 modId + relationType），
 * 但安装流程必须只有一份 —— 下载、SHA1 校验、落盘、进度帧、取消、路径穿越防护
 * 这些逻辑一旦复制两份，迟早会分叉。
 *
 * <p>因此：**适配层抹平差异，安装流水线只认这里的中立记录。**
 */
public interface ContentProvider {

    /** 这个提供方对应的协议枚举值。 */
    org.dendrite.proto.v1.ContentSource source();

    /** 人类可读的后端描述（写进日志与 UI 提示）。 */
    String backendDescription();

    /** 是否可用（探测一次，不要频繁调用）。 */
    boolean reachable();

    /** 搜索。 */
    Page search(Query query);

    /**
     * 列出某项目与当前实例兼容的版本（新→旧）。
     *
     * @param projectId 项目 ID；CurseForge 用的是数字 modId
     */
    List<Release> listReleases(String projectId, String gameVersion, LoaderKind loader, int limit);

    /**
     * 该项目是否允许第三方分发下载。
     *
     * <p>CurseForge 允许作者关闭分发；这类项目只能引导用户去官网手动下载。
     * Modrinth 全部允许，恒为 true。
     */
    boolean allowsDistribution(String projectId);

    // ------------------------------------------------------------------
    //  中立记录
    // ------------------------------------------------------------------

    /** 搜索请求。 */
    record Query(String text, String gameVersion, LoaderKind loader, String projectType,
                 int limit, int offset, Sort sort) {
    }

    /** 统一的排序语义。 */
    enum Sort {
        RELEVANCE, DOWNLOADS, FOLLOWS, UPDATED, NEWEST
    }

    /** 搜索结果里的一个项目。 */
    record Item(
            String projectId,
            String slug,
            String title,
            String description,
            String iconUrl,
            long downloads,
            long follows,
            List<String> categories,
            String license,
            String projectUrl,
            String latestVersionId,
            boolean compatible) {
    }

    /** 搜索页。 */
    record Page(List<Item> items, int totalHits, int offset) {
    }

    /**
     * 一个可下载文件。
     *
     * @param fileName 目标文件名（落盘用，会再做一次清洗）
     * @param url      下载地址；空串表示该源无法直接下载（需引导用户手动下载）
     * @param sha1     期望 SHA1；空串表示不校验
     */
    record Asset(String fileName, String url, long size, String sha1) {
    }

    /** 一条依赖声明。 */
    record Dep(String projectId, String versionId, boolean required) {
    }

    /** 一个可安装版本。 */
    record Release(
            String versionId,
            String versionNumber,
            String name,
            List<String> gameVersions,
            List<String> loaders,
            long publishedAtMs,
            long downloads,
            List<Asset> assets,
            List<Dep> dependencies) {
    }
}
