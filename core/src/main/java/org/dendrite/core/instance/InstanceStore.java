package org.dendrite.core.instance;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import org.dendrite.core.fs.GameDirectory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 实例持久化（{@code <配置目录>/instances.json}）。
 *
 * <p>写入采用「临时文件 + 原子移动」，避免进程被强杀时留下半个 JSON。
 */
public final class InstanceStore {

    private static final Logger LOG = LoggerFactory.getLogger(InstanceStore.class);
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "instances.json";

    /** 文件结构。 */
    private static final class Document {
        List<Instance> instances = new ArrayList<>();
        String defaultInstanceId;
    }

    private final Path configDir;
    private final List<Instance> instances;
    private String defaultInstanceId;

    private InstanceStore(Path configDir, List<Instance> instances, String defaultInstanceId) {
        this.configDir = configDir;
        this.instances = instances;
        this.defaultInstanceId = defaultInstanceId;
    }

    public static InstanceStore open(Path configDir) {
        Document document = read(configDir.resolve(FILE_NAME));
        List<Instance> instances = document == null || document.instances == null
                ? new ArrayList<>() : new ArrayList<>(document.instances);
        String defaultId = document == null ? null : document.defaultInstanceId;
        if (defaultId == null && !instances.isEmpty()) {
            defaultId = instances.get(0).id();
        }
        return new InstanceStore(configDir, instances, defaultId);
    }

    private static Document read(Path file) {
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Document.class);
        } catch (IOException | JsonSyntaxException e) {
            LOG.warn("读取 {} 失败，将按空数据处理：{}", file.getFileName(), e.toString());
            return null;
        }
    }

    // ------------------------------------------------------------------

    public synchronized List<Instance> instances() {
        return List.copyOf(instances);
    }

    public synchronized Optional<Instance> byId(String id) {
        return instances.stream().filter(instance -> instance.id().equals(id)).findFirst();
    }

    /**
     * 按 ID 或按名字查找。
     *
     * <p>UI 里传来的是实例 ID；但为了兼容早期把「版本 ID 当实例 ID」的调用方，
     * 这里额外支持按 versionId 回退匹配。
     */
    public synchronized Optional<Instance> resolve(String idOrVersion) {
        if (idOrVersion == null || idOrVersion.isBlank()) {
            return Optional.empty();
        }
        Optional<Instance> byId = byId(idOrVersion);
        if (byId.isPresent()) {
            return byId;
        }
        return instances.stream()
                .filter(instance -> instance.versionId().equals(idOrVersion))
                .findFirst();
    }

    public synchronized String defaultInstanceId() {
        return defaultInstanceId;
    }

    public synchronized void setDefault(String id) {
        if (byId(id).isEmpty()) {
            throw new IllegalArgumentException("实例不存在：" + id);
        }
        defaultInstanceId = id;
        persist();
    }

    public synchronized Instance put(Instance instance) {
        instances.removeIf(existing -> existing.id().equals(instance.id()));
        instances.add(instance);
        if (defaultInstanceId == null) {
            defaultInstanceId = instance.id();
        }
        persist();
        return instance;
    }

    public synchronized boolean remove(String id) {
        boolean removed = instances.removeIf(instance -> instance.id().equals(id));
        if (removed) {
            if (id.equals(defaultInstanceId)) {
                defaultInstanceId = instances.isEmpty() ? null : instances.get(0).id();
            }
            persist();
        }
        return removed;
    }

    /** 首次使用时按已有版本自动建实例，让"装了版本就能玩"成立。 */
    public synchronized List<Instance> seedFromVersions(GameDirectory game) {
        List<String> versions = game.installedVersions();
        List<Instance> created = new ArrayList<>();
        for (String versionId : versions) {
            boolean exists = instances.stream()
                    .anyMatch(instance -> instance.versionId().equals(versionId));
            if (exists) {
                continue;
            }
            created.add(put(Instance.create(versionId, versionId,
                    GameDirectory.Isolation.ISOLATED)));
        }
        if (!created.isEmpty()) {
            LOG.info("已根据已安装版本自动创建 {} 个实例", created.size());
        }
        return created;
    }

    private void persist() {
        Document document = new Document();
        document.instances = new ArrayList<>(instances);
        document.defaultInstanceId = defaultInstanceId;
        try {
            Files.createDirectories(configDir);
            Path file = configDir.resolve(FILE_NAME);
            Path tmp = file.resolveSibling(FILE_NAME + ".tmp");
            Files.writeString(tmp, GSON.toJson(document), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("写入实例数据失败：" + e.getMessage(), e);
        }
    }
}
