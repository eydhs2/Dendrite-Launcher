package org.dendrite.core.grpc;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.dendrite.core.crash.CrashAnalyzer;
import org.dendrite.core.java.JavaRuntimeInfo;
import org.dendrite.core.java.JavaSuitability;
import org.dendrite.proto.v1.AdviceSeverity;
import org.dendrite.proto.v1.CrashCategory;
import org.dendrite.proto.v1.CrashFinding;
import org.dendrite.proto.v1.Evidence;
import org.dendrite.proto.v1.JavaRuntime;
import org.dendrite.proto.v1.LogSource;
import org.dendrite.proto.v1.SuggestedAction;

import java.util.List;
import java.util.Locale;

/** 领域模型 → protobuf 消息的映射。集中放一处，避免各处重复拼装。 */
public final class ProtoMapper {

    private static final Logger LOG = LoggerFactory.getLogger(ProtoMapper.class);

    private ProtoMapper() {
    }

    /** 把一个探测到的 Java 运行时转成 proto 消息。 */
    public static JavaRuntime toProto(JavaRuntimeInfo info, int requiredMajor) {
        int score = JavaSuitability.score(info, requiredMajor);
        return JavaRuntime.newBuilder()
                .setPath(info.executable().toString())
                .setHome(info.home() == null ? "" : info.home().toString())
                .setVendor(nullToEmpty(info.vendor()))
                .setVersionString(nullToEmpty(info.versionString()))
                .setMajorVersion(info.majorVersion())
                .setArch(info.arch())
                .setIs64Bit(info.is64Bit())
                .setSource(info.source())
                .setSuitabilityScore(score)
                .addAllFeatures(info.features() == null ? List.of() : info.features())
                .setProbeDurationMs(info.probeMillis())
                .build();
    }

    /** CrashAnalyzer.Finding → CrashFinding。 */
    public static CrashFinding toProto(CrashAnalyzer.Finding finding) {
        CrashFinding.Builder builder = CrashFinding.newBuilder()
                .setRuleId(finding.ruleId())
                .setCategory(parseEnum(CrashCategory.class, "CRASH_CATEGORY_" + finding.category(),
                        CrashCategory.CRASH_CATEGORY_OTHER))
                .setSeverity(parseEnum(AdviceSeverity.class, "ADVICE_SEVERITY_" + finding.severity(),
                        AdviceSeverity.ADVICE_SEVERITY_WARNING))
                .setTitle(finding.title())
                .setAdvice(finding.advice())
                .setConfidence(finding.confidence())
                .addAllRelatedMods(finding.relatedMods())
                .addAllDecisionPath(finding.decisionPath());

        for (String action : finding.actions()) {
            SuggestedAction mapped = parseEnum(SuggestedAction.class,
                    "SUGGESTED_ACTION_" + action, SuggestedAction.SUGGESTED_ACTION_UNSPECIFIED);
            if (mapped != SuggestedAction.SUGGESTED_ACTION_UNSPECIFIED) {
                builder.addActions(mapped);
            }
        }

        for (CrashAnalyzer.Evidence evidence : finding.evidence()) {
            if (evidence.excerpt() == null || evidence.excerpt().isEmpty()) {
                continue;
            }
            builder.addEvidence(Evidence.newBuilder()
                    .setSource(LogSource.LOG_SOURCE_LAUNCHER)
                    .setLineNumber(evidence.lineNumber())
                    .setExcerpt(evidence.excerpt())
                    .setPattern(nullToEmpty(evidence.pattern()))
                    .build());
        }
        return builder.build();
    }

    /** CrashAnalyzer.Analysis → CrashAnalysisResponse。 */
    public static org.dendrite.proto.v1.CrashAnalysisResponse toAnalysisProto(
            CrashAnalyzer.Analysis analysis) {
        org.dendrite.proto.v1.CrashAnalysisResponse.Builder builder =
                org.dendrite.proto.v1.CrashAnalysisResponse.newBuilder()
                        .setPrimaryRuleId(analysis.primaryRuleId())
                        .setCrashed(analysis.crashed())
                        .setAnalysisComplete(analysis.complete())
                        .addAllKeywords(analysis.keywords())
                        .setCrashReportExcerpt(analysis.crashReportExcerpt())
                        .addAllRelatedMods(analysis.relatedMods())
                        .setElapsedMs(analysis.elapsedMs())
                        .setEngineVersion(analysis.engineVersion());
        for (CrashAnalyzer.Finding finding : analysis.findings()) {
            builder.addFindings(toProto(finding));
        }
        return builder.build();
    }

    /**
     * 按名字解析 proto 枚举。
     *
     * <p>proto3 的枚举值名是**包级唯一**的，因此都带前缀（{@code CRASH_CATEGORY_*}）。
     * 规则文件里只写后缀，这里补齐前缀；未识别时回退到默认值而不是抛异常——
     * 规则写错了不应该让整个 RPC 失败。
     */
    private static <E extends Enum<E>> E parseEnum(Class<E> type, String name, E fallback) {
        try {
            return Enum.valueOf(type, name.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            LOG.warn("未知的枚举值：{}（{}），已回退到 {}", name, type.getSimpleName(), fallback);
            return fallback;
        }
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }
}
