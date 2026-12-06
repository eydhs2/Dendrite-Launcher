package org.dendrite.core.grpc;

import com.google.protobuf.Empty;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.instance.Instance;
import org.dendrite.core.instance.InstanceDetails;
import org.dendrite.core.instance.InstanceIconResolver;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.CloneInstanceRequest;
import org.dendrite.proto.v1.CreateInstanceRequest;
import org.dendrite.proto.v1.DeleteInstanceRequest;
import org.dendrite.proto.v1.DeleteInstanceResponse;
import org.dendrite.proto.v1.InstanceInfo;
import org.dendrite.proto.v1.InstanceIsolationMode;
import org.dendrite.proto.v1.InstanceList;
import org.dendrite.proto.v1.InstanceRef;
import org.dendrite.proto.v1.InstanceServiceGrpc;
import org.dendrite.proto.v1.UpdateInstanceRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * {@code InstanceService} 实现：实例增删改查与克隆。
 *
 * <p>设计要点：
 * <ul>
 *   <li>实例只是「玩家管理的单位」，磁盘上的事实来源仍是 {@code versions/<id>}；</li>
 *   <li>游戏版本/加载器/模组数**不落库**，每次从版本 JSON 现算（{@link InstanceDetails}），
 *       避免出现"实例配置与磁盘不一致"；</li>
 *   <li>删除实例时默认只删配置，只有显式要求且没有其它实例引用同一版本时才删游戏文件。</li>
 * </ul>
 */
public final class InstanceServiceImpl extends InstanceServiceGrpc.InstanceServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(InstanceServiceImpl.class);

    private final GameDirectory game;
    private final InstanceStore store;
    private final Predicate<String> isRunning;
    /** 新实例默认值的来源；为空时用内置缺省（兼容老调用方与测试）。 */
    private final LauncherConfig launcherConfig;

    public InstanceServiceImpl(GameDirectory game, InstanceStore store,
                               Predicate<String> isRunning) {
        this(game, store, isRunning, null);
    }

    public InstanceServiceImpl(GameDirectory game, InstanceStore store,
                               Predicate<String> isRunning, LauncherConfig launcherConfig) {
        this.game = game;
        this.store = store;
        this.isRunning = isRunning == null ? id -> false : isRunning;
        this.launcherConfig = launcherConfig;
    }

    /** 当前生效的新实例默认值。 */
    private LauncherConfig.InstanceDefaults defaults() {
        return launcherConfig == null
                ? LauncherConfig.defaults().instanceDefaults()
                : launcherConfig.instanceDefaults();
    }

    // ------------------------------------------------------------------

    @Override
    public void listInstances(Empty request, StreamObserver<InstanceList> observer) {
        try {
            // 首次运行时按已安装版本自动补齐实例，避免"有版本但列表是空的"
            store.seedFromVersions(game);

            List<InstanceInfo> infos = store.instances().stream()
                    .map(this::toProto)
                    .toList();
            observer.onNext(InstanceList.newBuilder()
                    .addAllInstances(infos)
                    .setDefaultInstanceId(nullToEmpty(store.defaultInstanceId()))
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("读取实例列表失败", e));
        }
    }

    @Override
    public void getInstance(InstanceRef request, StreamObserver<InstanceInfo> observer) {
        try {
            Optional<Instance> found = store.resolve(request.getInstanceId());
            if (found.isEmpty()) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("实例不存在：" + request.getInstanceId())
                        .asRuntimeException());
                return;
            }
            observer.onNext(toProto(found.get()));
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("读取实例失败", e));
        }
    }

    @Override
    public void createInstance(CreateInstanceRequest request,
                               StreamObserver<InstanceInfo> observer) {
        try {
            String versionId = request.getGameVersion();
            if (versionId == null || versionId.isBlank()) {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("必须指定 game_version（要绑定的版本 ID）")
                        .asRuntimeException());
                return;
            }
            // 「未指定」交给全局默认值：老客户端不传 isolation / 内存时也跟随用户在设置页里的选择
            LauncherConfig.InstanceDefaults defaults = defaults();
            GameDirectory.Isolation isolation = switch (request.getIsolation()) {
                case INSTANCE_ISOLATION_MODE_SHARED -> GameDirectory.Isolation.SHARED;
                case INSTANCE_ISOLATION_MODE_ISOLATED -> GameDirectory.Isolation.ISOLATED;
                default -> defaults.isolated()
                        ? GameDirectory.Isolation.ISOLATED : GameDirectory.Isolation.SHARED;
            };

            Instance instance = new Instance(
                    Instance.newId(),
                    request.getName().isBlank() ? versionId : request.getName(),
                    versionId,
                    request.getJavaPath(),
                    request.getMaxMemoryMb() > 0 ? request.getMaxMemoryMb() : defaults.maxMemoryMb(),
                    0,
                    defaults.windowWidth(),
                    defaults.windowHeight(),
                    isolation,
                    request.getIconPath(),
                    "",
                    defaults.extraJvmArgs(),
                    defaults.extraGameArgs(),
                    System.currentTimeMillis(),
                    0,
                    0);

            store.put(instance);
            ensureInstanceDirs(instance);
            LOG.info("已创建实例：{}（版本 {}，隔离 {}）",
                    instance.name(), instance.versionId(), isolation);
            observer.onNext(toProto(instance));
            observer.onCompleted();
        } catch (IllegalArgumentException e) {
            observer.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage())
                    .asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("创建实例失败", e));
        }
    }

    @Override
    public void updateInstance(UpdateInstanceRequest request,
                               StreamObserver<InstanceInfo> observer) {
        try {
            InstanceInfo patch = request.getInstance();
            Optional<Instance> existing = store.resolve(patch.getInstanceId());
            if (existing.isEmpty()) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("实例不存在：" + patch.getInstanceId())
                        .asRuntimeException());
                return;
            }
            Instance base = existing.get();

            GameDirectory.Isolation isolation = patch.getIsolation()
                    == InstanceIsolationMode.INSTANCE_ISOLATION_MODE_SHARED
                    ? GameDirectory.Isolation.SHARED : base.isolation();

            // Java：clear_java_path 是「显式清空」（恢复跟随全局默认 / 自动选择）；
            // 不传时保持历史语义——空串 = 不修改，避免旧客户端整包提交误清清实例 pin。
            String javaPath = request.getClearJavaPath()
                    ? ""
                    : patch.getJavaPath().isBlank() ? base.javaPath() : patch.getJavaPath();

            Instance updated = new Instance(
                    base.id(),
                    patch.getName().isBlank() ? base.name() : patch.getName(),
                    base.versionId(),
                    javaPath,
                    patch.getMaxMemoryMb() > 0 ? patch.getMaxMemoryMb() : base.maxMemoryMb(),
                    patch.getMinMemoryMb() >= 0 ? patch.getMinMemoryMb() : base.minMemoryMb(),
                    patch.getGameWindowWidth() > 0 ? patch.getGameWindowWidth() : base.windowWidth(),
                    patch.getGameWindowHeight() > 0 ? patch.getGameWindowHeight() : base.windowHeight(),
                    isolation,
                    // 客户端整包提交：空路径明确清除自定义图标，恢复自动发现。
                    patch.getIconPath(),
                    patch.getNotes().isBlank() ? base.notes() : patch.getNotes(),
                    patch.getExtraJvmArgsCount() > 0
                            ? patch.getExtraJvmArgsList() : base.extraJvmArgs(),
                    patch.getExtraGameArgsCount() > 0
                            ? patch.getExtraGameArgsList() : base.extraGameArgs(),
                    base.createdAtMs(),
                    base.lastPlayedAtMs(),
                    base.totalPlayTimeMs());

            store.put(updated);
            ensureInstanceDirs(updated);
            LOG.info("已更新实例：{}（Java：{}）", updated.id(),
                    updated.javaPath().isBlank() ? "自动选择" : updated.javaPath());
            observer.onNext(toProto(updated));
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("更新实例失败", e));
        }
    }

    @Override
    public void deleteInstance(DeleteInstanceRequest request,
                               StreamObserver<DeleteInstanceResponse> observer) {
        try {
            Optional<Instance> found = store.resolve(request.getInstanceId());
            if (found.isEmpty()) {
                observer.onNext(DeleteInstanceResponse.newBuilder()
                        .setDeleted(false)
                        .setReason("实例不存在")
                        .build());
                observer.onCompleted();
                return;
            }
            Instance instance = found.get();

            if (isRunning.test(instance.id())) {
                observer.onNext(DeleteInstanceResponse.newBuilder()
                        .setDeleted(false)
                        .setReason("该实例正在运行，请先停止游戏")
                        .build());
                observer.onCompleted();
                return;
            }

            store.remove(instance.id());

            String reason = "";
            if (request.getDeleteGameFiles()) {
                boolean shared = store.instances().stream()
                        .anyMatch(other -> other.versionId().equals(instance.versionId()));
                if (shared) {
                    reason = "还有其它实例使用同一版本，已保留游戏文件";
                } else {
                    deleteRecursively(game.versionDir(instance.versionId()));
                    reason = "已删除实例与游戏文件";
                }
            } else {
                reason = "已删除实例配置（游戏文件保留）";
            }

            LOG.info("已删除实例 {}：{}", instance.id(), reason);
            observer.onNext(DeleteInstanceResponse.newBuilder()
                    .setDeleted(true)
                    .setReason(reason)
                    .build());
            observer.onCompleted();
        } catch (RuntimeException e) {
            observer.onError(internal("删除实例失败", e));
        }
    }

    @Override
    public void cloneInstance(CloneInstanceRequest request,
                              StreamObserver<InstanceInfo> observer) {
        try {
            Optional<Instance> found = store.resolve(request.getSourceInstanceId());
            if (found.isEmpty()) {
                observer.onError(Status.NOT_FOUND
                        .withDescription("源实例不存在：" + request.getSourceInstanceId())
                        .asRuntimeException());
                return;
            }
            Instance source = found.get();
            String newName = request.getNewName().isBlank()
                    ? source.name() + " - 副本" : request.getNewName();

            // 克隆产生新的实例 ID，但复用同一个版本；隔离模式下需要复制数据目录
            Instance clone = new Instance(
                    Instance.newId(),
                    newName,
                    source.versionId(),
                    source.javaPath(),
                    source.maxMemoryMb(),
                    source.minMemoryMb(),
                    source.windowWidth(),
                    source.windowHeight(),
                    source.isolation(),
                    source.iconPath(),
                    source.notes(),
                    source.extraJvmArgs(),
                    source.extraGameArgs(),
                    System.currentTimeMillis(),
                    0,
                    0);

            // 隔离模式下每个实例的数据目录就是 versions/<id>，因此克隆需要独立版本目录
            if (source.isolation() == GameDirectory.Isolation.ISOLATED) {
                String clonedVersionId = source.versionId() + "-copy-" + clone.id().substring(0, 6);
                copyVersionDir(source.versionId(), clonedVersionId,
                        request.getCopyMods(), request.getCopySaves(), request.getCopyConfig());
                clone = new Instance(
                        clone.id(), clone.name(), clonedVersionId, clone.javaPath(),
                        clone.maxMemoryMb(), clone.minMemoryMb(), clone.windowWidth(),
                        clone.windowHeight(), clone.isolation(), clone.iconPath(), clone.notes(),
                        clone.extraJvmArgs(), clone.extraGameArgs(), clone.createdAtMs(), 0, 0);
            }

            store.put(clone);
            ensureInstanceDirs(clone);
            LOG.info("已克隆实例：{} -> {}（版本 {}）",
                    source.id(), clone.id(), clone.versionId());
            observer.onNext(toProto(clone));
            observer.onCompleted();
        } catch (IOException e) {
            observer.onError(Status.INTERNAL
                    .withDescription("克隆实例失败：" + e.getMessage()).asRuntimeException());
        } catch (RuntimeException e) {
            observer.onError(internal("克隆实例失败", e));
        }
    }

    // ------------------------------------------------------------------

    private InstanceInfo toProto(Instance instance) {
        InstanceDetails.Details details = InstanceDetails.resolve(game, instance);
        Path dataDir = game.instanceDataDir(instance.versionId(), instance.isolation());
        InstanceIconResolver.Icon icon = InstanceIconResolver.resolveIcon(
                instance.iconPath(), game.versionDir(instance.versionId()), details.loader());

        return InstanceInfo.newBuilder()
                .setInstanceId(instance.id())
                .setName(instance.name())
                .setGameVersion(nullToEmpty(details.gameVersion()))
                .setLoader(details.loader())
                .setLoaderVersion(nullToEmpty(details.loaderVersion()))
                .setIsolation(instance.isolation() == GameDirectory.Isolation.SHARED
                        ? InstanceIsolationMode.INSTANCE_ISOLATION_MODE_SHARED
                        : InstanceIsolationMode.INSTANCE_ISOLATION_MODE_ISOLATED)
                .setMinecraftDir(dataDir.toString())
                .setJavaPath(nullToEmpty(instance.javaPath()))
                .setMaxMemoryMb(instance.maxMemoryMb())
                .setMinMemoryMb(instance.minMemoryMb())
                .setGameWindowWidth(instance.windowWidth())
                .setGameWindowHeight(instance.windowHeight())
                .setIconPath(nullToEmpty(instance.iconPath()))
                .setIconDataUrl(icon.dataUrl())
                .setDefaultIconKey(icon.defaultKey())
                .setCreatedAtMs(instance.createdAtMs())
                .setLastPlayedAtMs(instance.lastPlayedAtMs())
                .setTotalPlayTimeMs(instance.totalPlayTimeMs())
                .setModCount(details.modCount())
                .setIsRunning(isRunning.test(instance.id()))
                .setNotes(nullToEmpty(instance.notes()))
                .addAllExtraJvmArgs(instance.extraJvmArgs())
                .addAllExtraGameArgs(instance.extraGameArgs())
                // 版本是否真的在当前生效目录里：切目录后旧实例会变成 false，界面要能提示
                .setVersionInstalled(Files.isRegularFile(game.versionJson(instance.versionId())))
                .build();
    }

    private void ensureInstanceDirs(Instance instance) {
        try {
            game.ensureLayout(instance.versionId(), instance.isolation());
        } catch (IOException e) {
            LOG.warn("创建实例目录结构失败：{}（{}）", instance.id(), e.toString());
        }
    }

    private void copyVersionDir(String fromVersion, String toVersion,
                                boolean copyMods, boolean copySaves, boolean copyConfig)
            throws IOException {
        Path from = game.versionDir(fromVersion);
        Path to = game.versionDir(toVersion);
        if (!Files.isDirectory(from)) {
            throw new IOException("源版本目录不存在：" + from);
        }
        Files.createDirectories(to);

        // 版本元数据与本体必须复制，否则新实例无法启动
        for (String name : new String[]{fromVersion + ".json", fromVersion + ".jar"}) {
            Path source = from.resolve(name);
            if (Files.isRegularFile(source)) {
                String targetName = name.replace(fromVersion, toVersion);
                Files.copy(source, to.resolve(targetName),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        }

        if (copyMods) {
            copyDirectory(from.resolve("mods"), to.resolve("mods"));
        }
        if (copySaves) {
            copyDirectory(from.resolve("saves"), to.resolve("saves"));
        }
        if (copyConfig) {
            copyDirectory(from.resolve("config"), to.resolve("config"));
        }
    }

    private static void copyDirectory(Path from, Path to) throws IOException {
        if (!Files.isDirectory(from)) {
            return;
        }
        try (var stream = Files.walk(from)) {
            for (Path source : stream.toList()) {
                Path relative = from.relativize(source);
                Path target = to.resolve(relative.toString());
                if (Files.isDirectory(source)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void deleteRecursively(Path path) {
        if (!Files.exists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(item -> {
                try {
                    Files.deleteIfExists(item);
                } catch (IOException e) {
                    LOG.warn("删除失败：{}（{}）", item, e.toString());
                }
            });
        } catch (IOException e) {
            LOG.warn("遍历删除失败：{}（{}）", path, e.toString());
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static RuntimeException internal(String what, RuntimeException cause) {
        LOG.error("{}：{}", what, cause.toString());
        return Status.INTERNAL.withDescription(what + "：" + cause.getMessage())
                .asRuntimeException();
    }
}
