package org.dendrite.core.grpc;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.crash.CrashAnalyzer;
import org.dendrite.proto.v1.CrashAnalysisResponse;
import org.dendrite.proto.v1.CrashRequest;
import org.dendrite.proto.v1.CrashServiceGrpc;
import org.dendrite.proto.v1.ModInfo;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * {@code CrashService} 实现。
 *
 * <p>协议设计上优先接收 {@code log_path} 而不是 {@code log_text}：
 * 崩溃日志动辄几 MB，让 Core 自己读盘比把字符串跨进程搬一遍划算得多
 * （见 launcher.proto 文件头第 7 条）。
 */
public final class CrashServiceImpl extends CrashServiceGrpc.CrashServiceImplBase {

    private static final Logger LOG = LoggerFactory.getLogger(CrashServiceImpl.class);

    private final CrashAnalyzer analyzer;

    public CrashServiceImpl(CrashAnalyzer analyzer) {
        this.analyzer = analyzer;
    }

    @Override
    public void analyzeCrash(CrashRequest request, StreamObserver<CrashAnalysisResponse> observer) {
        try {
            String logText;
            if (!request.getLogPath().isBlank()) {
                Path path = Path.of(request.getLogPath());
                if (!Files.isRegularFile(path)) {
                    observer.onError(Status.INVALID_ARGUMENT
                            .withDescription("日志文件不存在：" + path)
                            .asRuntimeException());
                    return;
                }
                logText = readBounded(path, request.getMaxLogBytes());
            } else if (!request.getLogText().isEmpty()) {
                logText = request.getLogText();
            } else if (!request.getCrashReportPath().isBlank()) {
                Path path = Path.of(request.getCrashReportPath());
                if (!Files.isRegularFile(path)) {
                    observer.onError(Status.INVALID_ARGUMENT
                            .withDescription("崩溃报告不存在：" + path)
                            .asRuntimeException());
                    return;
                }
                logText = readBounded(path, request.getMaxLogBytes());
            } else {
                observer.onError(Status.INVALID_ARGUMENT
                        .withDescription("必须提供 log_text、log_path 或 crash_report_path 之一")
                        .asRuntimeException());
                return;
            }

            List<String> modNames = new ArrayList<>(request.getModsCount());
            for (ModInfo mod : request.getModsList()) {
                if (mod.getEnabled()) {
                    modNames.add(mod.getName().isBlank() ? mod.getFileName() : mod.getName());
                }
            }

            CrashAnalyzer.CrashInput input = new CrashAnalyzer.CrashInput(
                    logText,
                    request.getExitCode(),
                    request.getMinecraftVersion(),
                    request.getLoader().name(),
                    request.getJavaVersion(),
                    modNames,
                    request.getMaxLogBytes());

            CrashAnalyzer.Analysis analysis = analyzer.analyze(input);

            // 证据每条例仅 1 行，体积可控，因此默认随结论返回——
            // "可解释"是本引擎的核心卖点，UI 需要它来展示"为什么这么判断"。
            CrashAnalysisResponse response = ProtoMapper.toAnalysisProto(analysis);
            observer.onNext(response);
            observer.onCompleted();

            LOG.info("崩溃分析完成：primary={} findings={} 耗时={}ms",
                    analysis.primaryRuleId(), analysis.findings().size(), analysis.elapsedMs());
        } catch (IOException e) {
            LOG.error("读取崩溃日志失败", e);
            observer.onError(Status.INTERNAL
                    .withDescription("读取日志失败：" + e.getMessage())
                    .asRuntimeException());
        } catch (RuntimeException e) {
            LOG.error("崩溃分析失败", e);
            observer.onError(Status.INTERNAL
                    .withDescription("崩溃分析失败：" + e.getMessage())
                    .asRuntimeException());
        }
    }

    /** 只读取需要的尾部字节，避免把 200MB 的日志整个读进内存。 */
    private static String readBounded(Path path, int maxBytes) throws IOException {
        long size = Files.size(path);
        int limit = maxBytes > 0 ? maxBytes : CrashAnalyzer.DEFAULT_MAX_LOG_BYTES;
        if (size <= limit) {
            return Files.readString(path, StandardCharsets.UTF_8);
        }
        byte[] tail = new byte[limit];
        try (var channel = Files.newByteChannel(path)) {
            channel.position(size - limit);
            var buffer = java.nio.ByteBuffer.wrap(tail);
            while (buffer.hasRemaining() && channel.read(buffer) > 0) {
                // 继续读
            }
        }
        LOG.info("日志过大（{} 字节），只读取尾部 {} 字节", size, limit);
        return new String(tail, StandardCharsets.UTF_8);
    }
}
