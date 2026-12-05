package org.dendrite.core.instance;

import org.dendrite.core.fs.GameDirectory;

import java.util.List;

/**
 * 一个「实例」——玩家视角下的一套独立游戏环境。
 *
 * <p>与版本（{@code versions/<id>}）的关系：一个实例**绑定一个已安装的版本**，
 * 但额外携带自己的 Java、内存、窗口、隔离模式等配置。
 * 这与 HMCL 的模型一致：版本是磁盘上的东西，实例是玩家管理的单位。
 *
 * @param id             实例 ID（稳定，用于 RPC 引用）
 * @param name           显示名
 * @param versionId      绑定的版本目录名（{@code versions/<versionId>}）
 * @param javaPath       Java 路径；空 = 自动挑选
 * @param maxMemoryMb    最大内存
 * @param minMemoryMb    初始内存；0 = 不指定
 * @param windowWidth    游戏窗口宽
 * @param windowHeight   游戏窗口高
 * @param isolation      版本隔离模式
 * @param iconPath       图标路径；空 = 无
 * @param notes          备注
 * @param extraJvmArgs   额外 JVM 参数
 * @param extraGameArgs  额外游戏参数
 * @param createdAtMs    创建时间
 * @param lastPlayedAtMs 上次游玩时间；0 = 从未
 * @param totalPlayTimeMs 累计游玩时长
 */
public record Instance(
        String id,
        String name,
        String versionId,
        String javaPath,
        int maxMemoryMb,
        int minMemoryMb,
        int windowWidth,
        int windowHeight,
        GameDirectory.Isolation isolation,
        String iconPath,
        String notes,
        List<String> extraJvmArgs,
        List<String> extraGameArgs,
        long createdAtMs,
        long lastPlayedAtMs,
        long totalPlayTimeMs) {

    public Instance {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("实例 ID 不能为空");
        }
        if (versionId == null || versionId.isBlank()) {
            throw new IllegalArgumentException("实例必须绑定一个版本");
        }
        name = (name == null || name.isBlank()) ? versionId : name.trim();
        javaPath = javaPath == null ? "" : javaPath;
        isolation = isolation == null ? GameDirectory.Isolation.ISOLATED : isolation;
        iconPath = iconPath == null ? "" : iconPath;
        notes = notes == null ? "" : notes;
        extraJvmArgs = extraJvmArgs == null ? List.of() : List.copyOf(extraJvmArgs);
        extraGameArgs = extraGameArgs == null ? List.of() : List.copyOf(extraGameArgs);
        if (maxMemoryMb <= 0) {
            maxMemoryMb = 2048;
        }
        if (windowWidth <= 0) {
            windowWidth = 854;
        }
        if (windowHeight <= 0) {
            windowHeight = 480;
        }
    }

    /** 新建实例的默认配置。 */
    public static Instance create(String name, String versionId,
                                  GameDirectory.Isolation isolation) {
        return new Instance(
                newId(),
                name,
                versionId,
                "",
                2048,
                0,
                854,
                480,
                isolation,
                "",
                "",
                List.of(),
                List.of(),
                System.currentTimeMillis(),
                0,
                0);
    }

    /** 生成实例 ID（短、可读、可直接进 URL/日志）。 */
    public static String newId() {
        return java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    public Instance withName(String newName) {
        return new Instance(id, newName, versionId, javaPath, maxMemoryMb, minMemoryMb,
                windowWidth, windowHeight, isolation, iconPath, notes, extraJvmArgs,
                extraGameArgs, createdAtMs, lastPlayedAtMs, totalPlayTimeMs);
    }

    /** 记录一次游玩（启动时调用）。 */
    public Instance markPlayedAt(long timestampMs) {
        return new Instance(id, name, versionId, javaPath, maxMemoryMb, minMemoryMb,
                windowWidth, windowHeight, isolation, iconPath, notes, extraJvmArgs,
                extraGameArgs, createdAtMs, timestampMs, totalPlayTimeMs);
    }

    /** 结算一次游玩时长（退出时调用）。 */
    public Instance addPlayTime(long durationMs) {
        return new Instance(id, name, versionId, javaPath, maxMemoryMb, minMemoryMb,
                windowWidth, windowHeight, isolation, iconPath, notes, extraJvmArgs,
                extraGameArgs, createdAtMs, lastPlayedAtMs, totalPlayTimeMs + Math.max(0, durationMs));
    }
}
