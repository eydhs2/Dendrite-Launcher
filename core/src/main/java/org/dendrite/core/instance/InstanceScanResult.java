package org.dendrite.core.instance;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 一次完整扫描的结果：可玩条目 + 识别问题 + 统计。
 *
 * @param entries 扫描出的可玩条目（按版本 ID 排序，Classic 也在此）
 * @param issues  识别问题（含非阻断提示；按路径与类型排序）
 * @param stats   扫描统计
 */
public record InstanceScanResult(
        List<InstanceScanEntry> entries,
        List<InstanceScanIssue> issues,
        InstanceScanStats stats) {

    public InstanceScanResult {
        entries = entries == null ? List.of() : List.copyOf(entries);
        issues = issues == null ? List.of() : List.copyOf(issues);
    }

    /** 按版本 ID 查找扫描条目。 */
    public Optional<InstanceScanEntry> byId(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return entries.stream().filter(entry -> entry.id().equals(id)).findFirst();
    }

    /** 版本 ID → 扫描条目（叠加层合并时用）。 */
    public Map<String, InstanceScanEntry> byIdMap() {
        return entries.stream().collect(Collectors.toMap(
                InstanceScanEntry::id, Function.identity(), (first, ignored) -> first));
    }

    /** 阻断性问题（目录不会出现在列表里）。 */
    public List<InstanceScanIssue> blockingIssues() {
        return issues.stream().filter(InstanceScanIssue::blocking).toList();
    }
}
