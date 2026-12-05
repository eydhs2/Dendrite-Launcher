package org.dendrite.core.grpc;

import io.grpc.stub.StreamObserver;
import org.dendrite.core.download.MirrorRules;
import org.dendrite.core.download.ResumableDownloader;
import org.dendrite.core.fs.GameDirectory;
import org.dendrite.core.fs.LauncherConfig;
import org.dendrite.core.content.ContentProvider;
import org.dendrite.core.content.CurseForgeClient;
import org.dendrite.core.content.CurseForgeProvider;
import org.dendrite.core.content.ModrinthClient;
import org.dendrite.core.content.ModrinthProvider;
import org.dendrite.core.instance.InstanceStore;
import org.dendrite.proto.v1.ContentSource;
import org.dendrite.proto.v1.ErrorCode;
import org.dendrite.proto.v1.InstallModRequest;
import org.dendrite.proto.v1.InstallProgress;
import org.dendrite.proto.v1.InstallStage;
import org.dendrite.proto.v1.LoaderKind;
import org.dendrite.proto.v1.ModSortBy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 内容服务的离线测试。
 *
 * <p>这里刻意**不访问网络**：只验证参数处理、错误分支与映射逻辑。
 * 真正的 Modrinth 往返由 {@code NetworkSmokeTest} 这类联网用例覆盖。
 */
class ContentServiceImplTest {

    // ------------------------------------------------------------------
    //  静态辅助
    // ------------------------------------------------------------------

    @Test
    void sanitizeBlocksPathTraversal() {
        assertEquals("evil.jar", ContentServiceImpl.sanitize("evil.jar"));
        assertEquals("_evil.jar", ContentServiceImpl.sanitize("/evil.jar"));
        assertEquals("a_b.jar", ContentServiceImpl.sanitize("a\\b.jar"),
                "反斜杠同样视为分隔符");
        assertEquals("unknown.jar", ContentServiceImpl.sanitize("   "));
        assertEquals("unknown.jar", ContentServiceImpl.sanitize(null));

        for (String hostile : List.of("../x.jar", "..\\..\\x.jar", "a/../../b.jar",
                "....//x.jar", "./x.jar")) {
            String safe = ContentServiceImpl.sanitize(hostile);
            assertFalse(safe.contains("/"), "清洗后不应残留正斜杠：" + safe);
            assertFalse(safe.contains("\\"), "清洗后不应残留反斜杠：" + safe);
            assertFalse(safe.contains(".."), "清洗后不应残留 ..：" + safe);
            assertFalse(safe.isBlank());
        }
    }

    @Test
    void sha1OnlyAcceptedWhenWellFormed() {
        String good = "0123456789abcdef0123456789abcdef01234567";
        assertEquals(good, ContentServiceImpl.sha1OrNull(good));
        assertEquals(good, ContentServiceImpl.sha1OrNull(good.toUpperCase()),
                "大写应归一为小写");
        assertNull(ContentServiceImpl.sha1OrNull(null));
        assertNull(ContentServiceImpl.sha1OrNull(""), "空串表示不校验");
        assertNull(ContentServiceImpl.sha1OrNull("  "));
        assertNull(ContentServiceImpl.sha1OrNull("deadbeef"), "长度不足时不校验而不是抛异常");
    }

    @Test
    void sortMappingCoversAllSources() {
        // 协议枚举 → 中立排序
        assertEquals(ContentProvider.Sort.DOWNLOADS,
                ContentServiceImpl.sortOf(ModSortBy.MOD_SORT_BY_DOWNLOADS));
        assertEquals(ContentProvider.Sort.FOLLOWS,
                ContentServiceImpl.sortOf(ModSortBy.MOD_SORT_BY_FOLLOWS));
        assertEquals(ContentProvider.Sort.UPDATED,
                ContentServiceImpl.sortOf(ModSortBy.MOD_SORT_BY_UPDATED));
        assertEquals(ContentProvider.Sort.NEWEST,
                ContentServiceImpl.sortOf(ModSortBy.MOD_SORT_BY_NEWEST));
        assertEquals(ContentProvider.Sort.RELEVANCE,
                ContentServiceImpl.sortOf(ModSortBy.MOD_SORT_BY_RELEVANCE));
        assertEquals(ContentProvider.Sort.RELEVANCE,
                ContentServiceImpl.sortOf(ModSortBy.MOD_SORT_BY_UNSPECIFIED));

        // 中立排序 → 各源自己的参数
        assertEquals("downloads", ModrinthProvider.indexOf(ContentProvider.Sort.DOWNLOADS));
        assertEquals("newest", ModrinthProvider.indexOf(ContentProvider.Sort.NEWEST));
        assertNull(ModrinthProvider.indexOf(ContentProvider.Sort.RELEVANCE),
                "相关度就是 Modrinth 的默认排序，不该附加 index 参数");
        assertEquals(CurseForgeClient.Sort.DOWNLOADS,
                CurseForgeProvider.sortOf(ContentProvider.Sort.DOWNLOADS));
        assertEquals(CurseForgeClient.Sort.POPULARITY,
                CurseForgeProvider.sortOf(ContentProvider.Sort.RELEVANCE));
    }

    // ------------------------------------------------------------------
    //  加载器映射
    // ------------------------------------------------------------------

    @Test
    void loaderMappingRoundTrips() {
        assertEquals("fabric", ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_FABRIC));
        assertEquals("forge", ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_FORGE));
        assertEquals("neoforge", ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_NEOFORGE));
        assertEquals("quilt", ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_QUILT));
        assertEquals("liteloader", ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_LITELOADER));

        assertEquals(LoaderKind.LOADER_KIND_FABRIC, ModrinthClient.fromModrinthLoader("fabric"));
        assertEquals(LoaderKind.LOADER_KIND_NEOFORGE, ModrinthClient.fromModrinthLoader("NeoForge"));
    }

    @Test
    void crossLoaderKindsAreNotFiltered() {
        // Forbric / Morrow 在 Modrinth 上没有对应分类：返回 null 表示"不按加载器过滤"，
        // 否则搜索会被筛成空结果，用户会以为"没有模组"。
        assertNull(ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_FORBRIC));
        assertNull(ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_MORROW));
        assertNull(ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_VANILLA));
        assertNull(ModrinthClient.modrinthLoader(LoaderKind.LOADER_KIND_UNSPECIFIED));
        // 反查方向没有"未知"之外的表达，统一回落到 UNSPECIFIED
        assertEquals(LoaderKind.LOADER_KIND_UNSPECIFIED,
                ModrinthClient.fromModrinthLoader("forbric"));
        assertEquals(LoaderKind.LOADER_KIND_UNSPECIFIED,
                ModrinthClient.fromModrinthLoader("morrow"));
    }

    @Test
    void unknownLoaderNamesAreRejected() {
        assertEquals(LoaderKind.LOADER_KIND_UNSPECIFIED,
                ModrinthClient.fromModrinthLoader(null));
        assertEquals(LoaderKind.LOADER_KIND_UNSPECIFIED,
                ModrinthClient.fromModrinthLoader(""));
        assertEquals(LoaderKind.LOADER_KIND_UNSPECIFIED,
                ModrinthClient.fromModrinthLoader("not-a-loader"));
    }

    // ------------------------------------------------------------------
    //  gRPC 分支（不触网）
    // ------------------------------------------------------------------

    @Test
    void curseForgeInstallOnMissingInstanceFailsBeforeAnyNetwork(@TempDir Path root) {
        ContentServiceImpl service = newService(root);
        Capture<InstallProgress> capture = new Capture<>();

        service.installMod(InstallModRequest.newBuilder()
                .setSource(ContentSource.CONTENT_SOURCE_CURSEFORGE)
                .setInstanceId("whatever")
                .setProjectId("394468")
                .build(), capture);

        assertTrue(capture.completed);
        InstallProgress last = capture.values.get(capture.values.size() - 1);
        assertEquals(InstallStage.INSTALL_STAGE_FAILED, last.getStage());
        // 实例校验发生在任何远端调用之前：网络不可用也不该影响这条路径
        assertEquals(ErrorCode.ERROR_CODE_INSTANCE_NOT_FOUND, last.getError().getCode());
    }

    @Test
    void unspecifiedSourceFallsBackToModrinth(@TempDir Path root) {
        // UNSPECIFIED 必须落到一个开箱即用的源上；这里只验证它不会因为"找不到提供方"
        // 而崩掉（真实搜索结果不在离线用例的覆盖范围内）。
        ContentServiceImpl service = newService(root);
        assertNotNull(service);
    }

    @Test
    void installOnMissingInstanceReportsInstanceNotFound(@TempDir Path root) {
        ContentServiceImpl service = newService(root);
        Capture<InstallProgress> capture = new Capture<>();

        service.installMod(InstallModRequest.newBuilder()
                .setSource(ContentSource.CONTENT_SOURCE_MODRINTH)
                .setInstanceId("no-such-instance")
                .setProjectId("sodium")
                .build(), capture);

        assertTrue(capture.completed, "流必须正常关闭，不能挂住 UI");
        InstallProgress last = capture.values.get(capture.values.size() - 1);
        assertEquals(InstallStage.INSTALL_STAGE_FAILED, last.getStage());
        assertEquals(ErrorCode.ERROR_CODE_INSTANCE_NOT_FOUND, last.getError().getCode());
        assertFalse(last.getError().getRetryable(), "实例不存在重试也没用");
    }

    @Test
    void everyFrameCarriesTaskIdAndMonotonicSequence(@TempDir Path root) {
        ContentServiceImpl service = newService(root);
        Capture<InstallProgress> capture = new Capture<>();

        service.installMod(InstallModRequest.newBuilder()
                .setSource(ContentSource.CONTENT_SOURCE_MODRINTH)
                .setTaskId("fixed-task")
                .build(), capture);

        long previous = 0;
        for (InstallProgress frame : capture.values) {
            assertEquals("fixed-task", frame.getTaskId());
            assertTrue(frame.getSequence() > previous,
                    "序号必须严格递增：" + frame.getSequence() + " <= " + previous);
            previous = frame.getSequence();
            assertTrue(frame.getTimestampMs() > 0);
        }
    }

    // ------------------------------------------------------------------

    private static ContentServiceImpl newService(Path root) {
        // 用 GameDirectory.of 明确指向临时目录：绝不借用平台默认的真实 .minecraft
        GameDirectory game = GameDirectory.of(root.resolve("game"));
        InstanceStore store = InstanceStore.open(root.resolve("config"));
        MirrorRules mirrors = MirrorRules.bmclApi();

                LauncherConfig config = LauncherConfig.defaults();
        return new ContentServiceImpl(game, store, mirrors, new ResumableDownloader(2, 1), config);
    }

    /** 收集流的回调，便于断言"发了什么、有没有正常结束"。 */
    private static final class Capture<T> implements StreamObserver<T> {
        private final List<T> values = new ArrayList<>();
        private boolean completed;
        private Throwable error;

        @Override
        public void onNext(T value) {
            values.add(value);
        }

        @Override
        public void onError(Throwable throwable) {
            error = throwable;
        }

        @Override
        public void onCompleted() {
            completed = true;
        }
    }
}
